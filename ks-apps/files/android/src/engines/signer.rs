//! Keystore management, X.509 certificate generation/inspection, ZIP alignment
//! and APK Signature Scheme v2 signing/verification.
//!
//! The keystore is a KS Files encrypted JSON container using PBKDF2-HMAC-SHA256
//! (120k iterations) + AES-256-CBC + HMAC-SHA256. RSA keys are standard PKCS#8
//! and certificates are standard self-signed X.509 v3 DER, so signed APKs
//! verify with Android's `apksigner` and package installers.

use std::fs;
use std::path::Path;

use aes::cipher::{BlockDecryptMut, BlockEncryptMut, KeyIvInit, block_padding::Pkcs7};
use base64::Engine as _;
use rand::RngCore;
use rsa::pkcs1::DecodeRsaPrivateKey;
use rsa::pkcs1v15::Pkcs1v15Sign;
use rsa::pkcs8::{DecodePrivateKey, EncodePrivateKey};
use rsa::traits::PublicKeyParts;
use rsa::{RsaPrivateKey, RsaPublicKey};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::core::bytes::{put_u32, put_u64, u32_at, u64_at};
use crate::core::error::{KsError, Result};
use crate::core::hash::{hmac_sha256, pbkdf2_hmac_sha256};
use crate::core::time::{civil_from_unix, now_unix, unix_from_civil, x509_time_string};
use crate::engines::zip::{Compression, ZipArchive, ZipWriteEntry, find_eocd, insert_block_before_cd, write_zip};

type Aes256CbcEnc = cbc::Encryptor<aes::Aes256>;
type Aes256CbcDec = cbc::Decryptor<aes::Aes256>;

pub const V2_BLOCK_ID: u32 = 0x7109_871a;
pub const ALG_RSA_PKCS1_SHA256: u32 = 0x0103;
const KDF_ITERATIONS: u32 = 120_000;
const KEYSTORE_FORMAT: &str = "ks-files-keystore-v1";

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct KeyEntry {
    pub alias: String,
    pub private_key_der: String,
    pub cert_der: String,
    pub created_at: i64,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct Keystore {
    pub entries: Vec<KeyEntry>,
}

impl Keystore {
    pub fn aliases(&self) -> Vec<String> {
        self.entries.iter().map(|e| e.alias.clone()).collect()
    }

    pub fn get(&self, alias: &str) -> Result<&KeyEntry> {
        self.entries
            .iter()
            .find(|e| e.alias == alias)
            .ok_or_else(|| KsError::new(format!("key alias '{alias}' was not found in the keystore")))
    }
}

#[derive(Serialize, Deserialize)]
struct EncryptedKeystore {
    format: String,
    kdf: String,
    iterations: u32,
    salt: String,
    iv: String,
    ciphertext: String,
    mac: String,
}

#[derive(Clone, Debug)]
pub struct CertificateInfo {
    pub subject: String,
    pub issuer: String,
    pub serial_hex: String,
    pub not_before: i64,
    pub not_after: i64,
    pub key_bits: usize,
    pub sha256_fingerprint: String,
    pub self_issued: bool,
}

fn b64(data: &[u8]) -> String {
    base64::engine::general_purpose::STANDARD.encode(data)
}

fn unb64(text: &str) -> Result<Vec<u8>> {
    base64::engine::general_purpose::STANDARD
        .decode(text)
        .map_err(|e| KsError::new(format!("invalid base64 in keystore: {e}")))
}

fn random_bytes(len: usize) -> Vec<u8> {
    let mut buf = vec![0u8; len];
    rand::thread_rng().fill_bytes(&mut buf);
    buf
}

fn keystore_key(password: &str, salt: &[u8], iterations: u32) -> [u8; 64] {
    let key = pbkdf2_hmac_sha256(password.as_bytes(), salt, iterations, 64);
    let mut out = [0u8; 64];
    out.copy_from_slice(&key);
    out
}

/// Encrypt and write the keystore. The file never contains plaintext private keys.
pub fn save_keystore(path: &Path, password: &str, store: &Keystore) -> Result<()> {
    if password.len() < 6 {
        return Err(KsError::new("keystore password must be at least 6 characters"));
    }
    let payload = serde_json::to_vec(store).map_err(|e| KsError::new(e.to_string()))?;
    let salt = random_bytes(16);
    let iv = random_bytes(16);
    let keys = keystore_key(password, &salt, KDF_ITERATIONS);
    let enc_key = &keys[..32];
    let mac_key = &keys[32..];
    let enc = Aes256CbcEnc::new(enc_key.into(), iv.as_slice().into());
    let ciphertext = enc.encrypt_padded_vec_mut::<Pkcs7>(&payload);
    let mut mac_input = Vec::with_capacity(16 + ciphertext.len());
    mac_input.extend_from_slice(&iv);
    mac_input.extend_from_slice(&ciphertext);
    let mac = hmac_sha256(mac_key, &mac_input);
    let file = EncryptedKeystore {
        format: KEYSTORE_FORMAT.into(),
        kdf: "PBKDF2-HMAC-SHA256".into(),
        iterations: KDF_ITERATIONS,
        salt: b64(&salt),
        iv: b64(&iv),
        ciphertext: b64(&ciphertext),
        mac: b64(&mac),
    };
    let json = serde_json::to_string_pretty(&file).map_err(|e| KsError::new(e.to_string()))?;
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::write(path, json)?;
    Ok(())
}

pub fn unlock_keystore(path: &Path, password: &str) -> Result<Keystore> {
    let text = fs::read_to_string(path).map_err(|e| KsError::new(format!("cannot read keystore: {e}")))?;
    let file: EncryptedKeystore = serde_json::from_str(&text)
        .map_err(|_| KsError::new("not a valid KS Files keystore file"))?;
    if file.format != KEYSTORE_FORMAT || file.kdf != "PBKDF2-HMAC-SHA256" {
        return Err(KsError::new("unsupported keystore format"));
    }
    let salt = unb64(&file.salt)?;
    let iv = unb64(&file.iv)?;
    let ciphertext = unb64(&file.ciphertext)?;
    let stored_mac = unb64(&file.mac)?;
    if iv.len() != 16 || stored_mac.len() != 32 {
        return Err(KsError::new("corrupt keystore parameters"));
    }
    let keys = keystore_key(password, &salt, file.iterations);
    let mut mac_input = Vec::with_capacity(iv.len() + ciphertext.len());
    mac_input.extend_from_slice(&iv);
    mac_input.extend_from_slice(&ciphertext);
    let actual_mac = hmac_sha256(&keys[32..], &mac_input);
    if !crate::core::hash::constant_time_eq(&actual_mac, &stored_mac) {
        return Err(KsError::new("wrong password or corrupted keystore"));
    }
    let dec = Aes256CbcDec::new((&keys[..32]).into(), iv.as_slice().into());
    let plain = dec
        .decrypt_padded_vec_mut::<Pkcs7>(&ciphertext)
        .map_err(|_| KsError::new("failed to decrypt keystore"))?;
    serde_json::from_slice(&plain).map_err(|e| KsError::new(format!("invalid keystore payload: {e}")))
}

pub fn generate_key_and_cert(alias: &str, common_name: &str, key_bits: usize, validity_days: i64) -> Result<KeyEntry> {
    if key_bits < 2048 || key_bits > 4096 {
        return Err(KsError::new("RSA key size must be between 2048 and 4096 bits"));
    }
    if alias.trim().is_empty() {
        return Err(KsError::new("key alias must not be empty"));
    }
    let mut rng = rand::thread_rng();
    let private = RsaPrivateKey::new(&mut rng, key_bits)
        .map_err(|e| KsError::new(format!("RSA key generation failed: {e}")))?;
    let cert = build_self_signed_cert(&private, common_name, validity_days)?;
    let key_der = private
        .to_pkcs8_der()
        .map_err(|e| KsError::new(format!("PKCS#8 encoding failed: {e}")))?;
    Ok(KeyEntry {
        alias: alias.trim().to_string(),
        private_key_der: b64(key_der.as_bytes()),
        cert_der: b64(&cert),
        created_at: now_unix(),
    })
}

pub fn create_keystore(
    path: &Path,
    password: &str,
    alias: &str,
    common_name: &str,
    key_bits: usize,
    validity_days: i64,
) -> Result<KeyEntry> {
    let entry = generate_key_and_cert(alias, common_name, key_bits, validity_days)?;
    let store = Keystore { entries: vec![entry.clone()] };
    save_keystore(path, password, &store)?;
    Ok(entry)
}

/// Import an unencrypted PKCS#8 or PKCS#1 PEM private key. If `cert_pem` is
/// provided it is used as the certificate; otherwise a self-signed certificate
/// is created for the imported key.
pub fn import_key_pem(
    path: &Path,
    _password: &str,
    alias: &str,
    key_pem: &str,
    cert_pem: Option<&str>,
    common_name: &str,
    validity_days: i64,
) -> Result<KeyEntry> {
    if key_pem.contains("ENCRYPTED PRIVATE KEY") {
        return Err(KsError::new("encrypted PEM private keys are not supported; decrypt it first with OpenSSL"));
    }
    let private = RsaPrivateKey::from_pkcs8_pem(key_pem.trim())
        .or_else(|_| RsaPrivateKey::from_pkcs1_pem(key_pem.trim()))
        .map_err(|_| KsError::new("could not parse PEM private key (PKCS#8 or PKCS#1 RSA expected)"))?;
    let cert_der = match cert_pem {
        Some(pem) if !pem.trim().is_empty() => decode_first_pem(pem, "CERTIFICATE")?,
        _ => build_self_signed_cert(&private, common_name, validity_days)?,
    };
    // Confirm cert is parseable.
    let _ = certificate_info(&cert_der)?;
    let key_der = private
        .to_pkcs8_der()
        .map_err(|e| KsError::new(format!("PKCS#8 encoding failed: {e}")))?;
    let _ = path;
    Ok(KeyEntry {
        alias: alias.trim().to_string(),
        private_key_der: b64(key_der.as_bytes()),
        cert_der: b64(&cert_der),
        created_at: now_unix(),
    })
}

pub fn add_entry_to_keystore(path: &Path, password: &str, new_entry: KeyEntry, create: bool) -> Result<()> {
    let mut store = if create {
        Keystore::default()
    } else {
        unlock_keystore(path, password)?
    };
    if store.entries.iter().any(|e| e.alias == new_entry.alias) {
        return Err(KsError::new(format!("alias '{}' already exists in the keystore", new_entry.alias)));
    }
    store.entries.push(new_entry);
    save_keystore(path, password, &store)
}

fn decode_first_pem(pem: &str, label: &str) -> Result<Vec<u8>> {
    let begin = format!("-----BEGIN {label}-----");
    let end = format!("-----END {label}-----");
    let start = pem
        .find(&begin)
        .ok_or_else(|| KsError::new(format!("missing {label} PEM block")))?
        + begin.len();
    let finish = pem[start..]
        .find(&end)
        .ok_or_else(|| KsError::new("truncated PEM block"))?
        + start;
    let body: String = pem[start..finish].chars().filter(|c| !c.is_whitespace()).collect();
    unb64(&body)
}

fn entry_private(entry: &KeyEntry) -> Result<RsaPrivateKey> {
    let der = unb64(&entry.private_key_der)?;
    RsaPrivateKey::from_pkcs8_der(&der).map_err(|e| KsError::new(format!("invalid private key: {e}")))
}

fn entry_cert(entry: &KeyEntry) -> Result<Vec<u8>> {
    unb64(&entry.cert_der)
}

// ---------------------------------------------------------------------------
// Minimal DER encoding
// ---------------------------------------------------------------------------

fn der_len(len: usize) -> Vec<u8> {
    if len < 0x80 {
        vec![len as u8]
    } else if len <= 0xff {
        vec![0x81, len as u8]
    } else if len <= 0xffff {
        vec![0x82, (len >> 8) as u8, len as u8]
    } else {
        vec![0x83, (len >> 16) as u8, (len >> 8) as u8, len as u8]
    }
}

fn der_tlv(tag: u8, content: &[u8]) -> Vec<u8> {
    let mut out = vec![tag];
    out.extend_from_slice(&der_len(content.len()));
    out.extend_from_slice(content);
    out
}

fn der_seq(parts: &[Vec<u8>]) -> Vec<u8> {
    der_tlv(0x30, &parts.concat())
}

fn der_int_bytes(bytes: &[u8]) -> Vec<u8> {
    let mut v = bytes.to_vec();
    while v.len() > 1 && v[0] == 0 {
        v.remove(0);
    }
    if v.first().map(|b| b & 0x80 != 0).unwrap_or(false) {
        v.insert(0, 0);
    }
    der_tlv(0x02, &v)
}

fn der_oid(oid: &[u8]) -> Vec<u8> {
    der_tlv(0x06, oid)
}

const OID_SHA256_WITH_RSA: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01, 0x0b];
const OID_COMMON_NAME: &[u8] = &[0x55, 0x04, 0x03];
const OID_ORG_NAME: &[u8] = &[0x55, 0x04, 0x0a];

fn x509_name(common_name: &str) -> Vec<u8> {
    let cn = der_seq(&[der_oid(OID_COMMON_NAME), der_tlv(0x0c, common_name.as_bytes())]);
    let org = der_seq(&[der_oid(OID_ORG_NAME), der_tlv(0x0c, b"KS Files")]);
    der_seq(&[der_tlv(0x31, &cn), der_tlv(0x31, &org)])
}

pub fn build_self_signed_cert(private: &RsaPrivateKey, common_name: &str, validity_days: i64) -> Result<Vec<u8>> {
    let cn = if common_name.trim().is_empty() { "KS Files Signing Key" } else { common_name.trim() };
    let pub_key = RsaPublicKey::from(private);
    let spki = rsa::pkcs8::EncodePublicKey::to_public_key_der(&pub_key)
        .map_err(|e| KsError::new(format!("failed to encode public key: {e}")))?;
    let alg = der_seq(&[der_oid(OID_SHA256_WITH_RSA), der_tlv(0x05, &[])]);
    let name = x509_name(cn);
    let now = now_unix();
    let not_before = now - 86_400;
    let not_after = now + validity_days.max(1) * 86_400;
    let validity = der_seq(&[
        der_tlv(0x17, x509_time_string(not_before).as_bytes()),
        der_tlv(0x17, x509_time_string(not_after).as_bytes()),
    ]);
    let serial_bytes = random_bytes(16);
    let mut serial = serial_bytes;
    serial[0] &= 0x7f;
    if serial.iter().all(|&b| b == 0) {
        serial[0] = 1;
    }
    let version = der_tlv(0xa0, &der_int_bytes(&[2]));
    let tbs = der_seq(&[
        version,
        der_int_bytes(&serial),
        alg.clone(),
        name.clone(),
        validity,
        name,
        spki.as_bytes().to_vec(),
    ]);
    let digest = Sha256::digest(&tbs);
    let signature = private
        .sign(Pkcs1v15Sign::new::<Sha256>(), &digest)
        .map_err(|e| KsError::new(format!("certificate signing failed: {e}")))?;
    let bitstring = der_tlv(0x03, &[&[0u8][..], &signature].concat());
    Ok(der_seq(&[tbs, alg, bitstring]))
}

// ---------------------------------------------------------------------------
// Minimal DER parsing for certificate info / signer public key
// ---------------------------------------------------------------------------

struct Tlv<'a> {
    tag: u8,
    content: &'a [u8],
    full: &'a [u8],
}

fn read_tlv<'a>(data: &'a [u8], pos: &mut usize) -> Result<Tlv<'a>> {
    let start = *pos;
    let tag = *data.get(*pos).ok_or_else(|| KsError::new("truncated DER"))?;
    *pos += 1;
    let first = *data.get(*pos).ok_or_else(|| KsError::new("truncated DER length"))?;
    *pos += 1;
    let len = if first & 0x80 == 0 {
        first as usize
    } else {
        let n = (first & 0x7f) as usize;
        if n == 0 || n > 4 {
            return Err(KsError::new("unsupported DER length"));
        }
        let mut l = 0usize;
        for _ in 0..n {
            let b = *data.get(*pos).ok_or_else(|| KsError::new("truncated DER length"))?;
            *pos += 1;
            l = (l << 8) | b as usize;
        }
        l
    };
    let end = pos.checked_add(len).ok_or_else(|| KsError::new("DER overflow"))?;
    if end > data.len() {
        return Err(KsError::new("DER element extends past input"));
    }
    let content = &data[*pos..end];
    *pos = end;
    Ok(Tlv { tag, content, full: &data[start..end] })
}

fn parse_children(content: &[u8]) -> Result<Vec<Tlv<'_>>> {
    let mut pos = 0;
    let mut out = Vec::new();
    while pos < content.len() {
        out.push(read_tlv(content, &mut pos)?);
    }
    Ok(out)
}

fn der_integer_hex(content: &[u8]) -> String {
    let hex = hex::encode(content);
    hex.trim_start_matches('0').to_string()
}

fn parse_x509_time(tlv: &Tlv<'_>) -> Result<i64> {
    let s = std::str::from_utf8(tlv.content).map_err(|_| KsError::new("invalid time"))?;
    let parse_num = |range: std::ops::Range<usize>| -> Result<i64> {
        s.get(range)
            .ok_or_else(|| KsError::new("truncated X.509 time"))?
            .parse::<i64>()
            .map_err(|_| KsError::new("invalid X.509 time"))
    };
    let (year, rest) = if tlv.tag == 0x17 {
        let yy = parse_num(0..2)?;
        (if yy >= 50 { 1900 + yy } else { 2000 + yy }, 2)
    } else if tlv.tag == 0x18 {
        (parse_num(0..4)?, 4)
    } else {
        return Err(KsError::new("unexpected time tag"));
    };
    let month = parse_num(rest..rest + 2)? as u32;
    let day = parse_num(rest + 2..rest + 4)? as u32;
    let hour = parse_num(rest + 4..rest + 6)? as u32;
    let minute = parse_num(rest + 6..rest + 8)? as u32;
    let second = parse_num(rest + 8..rest + 10)? as u32;
    Ok(unix_from_civil(year, month, day, hour, minute, second))
}

fn format_x509_time(secs: i64) -> String {
    let (y, mo, d, h, mi, s) = civil_from_unix(secs);
    format!("{y:04}-{mo:02}-{d:02} {h:02}:{mi:02}:{s:02} UTC")
}

fn parse_name(tlv: &Tlv<'_>) -> String {
    let mut parts = Vec::new();
    if let Ok(rdns) = parse_children(tlv.content) {
        for rdn in rdns {
            if let Ok(attrs) = parse_children(rdn.content) {
                for attr in attrs {
                    if let Ok(fields) = parse_children(attr.content) {
                        if fields.len() == 2 && fields[0].tag == 0x06 {
                            let label = if fields[0].content == OID_COMMON_NAME {
                                "CN"
                            } else if fields[0].content == OID_ORG_NAME {
                                "O"
                            } else {
                                "OID"
                            };
                            let value = String::from_utf8_lossy(fields[1].content).into_owned();
                            parts.push(format!("{label}={value}"));
                        }
                    }
                }
            }
        }
    }
    parts.join(", ")
}

fn parse_spki_rsa(spki_content: &[u8]) -> Result<RsaPublicKey> {
    let fields = parse_children(spki_content)?;
    if fields.len() < 2 || fields[1].tag != 0x03 || fields[1].content.is_empty() {
        return Err(KsError::new("invalid SPKI key bit string"));
    }
    let key_bytes = &fields[1].content[1..];
    let mut kp = 0;
    let rsa_seq = read_tlv(key_bytes, &mut kp)?;
    let ints = parse_children(rsa_seq.content)?;
    if ints.len() < 2 {
        return Err(KsError::new("invalid RSA public key"));
    }
    RsaPublicKey::new(
        rsa::BigUint::from_bytes_be(ints[0].content),
        rsa::BigUint::from_bytes_be(ints[1].content),
    )
    .map_err(|e| KsError::new(format!("invalid RSA public key: {e}")))
}

/// Parse certificate fields. Also used to obtain the public key for verification.
pub fn certificate_info(cert_der: &[u8]) -> Result<CertificateInfo> {
    let mut pos = 0;
    let cert = read_tlv(cert_der, &mut pos)?;
    if cert.tag != 0x30 {
        return Err(KsError::new("certificate is not a DER sequence"));
    }
    let cert_fields = parse_children(cert.content)?;
    if cert_fields.len() < 3 {
        return Err(KsError::new("truncated certificate"));
    }
    let tbs = &cert_fields[0];
    if tbs.tag != 0x30 {
        return Err(KsError::new("invalid tbsCertificate"));
    }
    let fields = parse_children(tbs.content)?;
    let mut idx = 0;
    if fields.first().map(|f| f.tag == 0xa0).unwrap_or(false) {
        idx = 1;
    }
    if fields.len() < idx + 6 {
        return Err(KsError::new("truncated tbsCertificate fields"));
    }
    let serial = der_integer_hex(fields[idx].content);
    let issuer = parse_name(&fields[idx + 2]);
    let validity = parse_children(fields[idx + 3].content).map_err(|_| KsError::new("invalid validity"))?;
    if validity.len() < 2 {
        return Err(KsError::new("invalid validity"));
    }
    let not_before = parse_x509_time(&validity[0])?;
    let not_after = parse_x509_time(&validity[1])?;
    let subject = parse_name(&fields[idx + 4]);
    let spki = &fields[idx + 5];
    let pub_key = parse_spki_rsa(spki.content)?;
    let self_issued = fields[idx + 2].full == fields[idx + 4].full;
    Ok(CertificateInfo {
        subject,
        issuer,
        serial_hex: serial,
        not_before,
        not_after,
        key_bits: pub_key.n().bits(),
        sha256_fingerprint: hex::encode(Sha256::digest(cert_der)),
        self_issued,
    })
}

// ---------------------------------------------------------------------------
// ZIP alignment and APK v2 signing
// ---------------------------------------------------------------------------

/// Rebuild the APK ZIP with 4-byte alignment for stored entries and 4096-byte
/// alignment for uncompressed native libraries (zipalign -p equivalent).
pub fn zipalign_apk(data: &[u8]) -> Result<Vec<u8>> {
    let archive = ZipArchive::read(data)?;
    let mut entries = Vec::with_capacity(archive.entries.len());
    for e in &archive.entries {
        let name = e.name.clone();
        if e.is_directory {
            entries.push(ZipWriteEntry::file(name, Vec::new()));
            continue;
        }
        let raw = archive.read_entry(e)?;
        let lower = name.to_ascii_lowercase();
        let (compression, align) = if lower.ends_with(".so") {
            (Some(Compression::Stored), 4096)
        } else if e.compression == 0 {
            (Some(Compression::Stored), 4)
        } else {
            (Some(Compression::Deflated), 0)
        };
        let mut ze = ZipWriteEntry::file(name, raw);
        ze.compression = compression;
        ze.align = align;
        ze.mod_time = Some(e.last_mod_time);
        ze.mod_date = Some(e.last_mod_date);
        entries.push(ze);
    }
    write_zip(&entries, &archive.comment_bytes)
}

#[derive(Clone, Debug)]
pub struct AlignmentReport {
    pub stored_entries: usize,
    pub unaligned_entries: Vec<String>,
    pub native_libs: Vec<String>,
    pub misaligned_native_libs: Vec<String>,
}

pub fn alignment_report(data: &[u8]) -> Result<AlignmentReport> {
    let archive = ZipArchive::read(data)?;
    let mut report = AlignmentReport {
        stored_entries: 0,
        unaligned_entries: Vec::new(),
        native_libs: Vec::new(),
        misaligned_native_libs: Vec::new(),
    };
    for e in &archive.entries {
        if e.is_directory || e.compression != 0 {
            continue;
        }
        report.stored_entries += 1;
        let (start, _) = archive.raw_compressed_range(e)?;
        if start % 4 != 0 {
            report.unaligned_entries.push(e.name.clone());
        }
        if e.name.to_ascii_lowercase().ends_with(".so") {
            report.native_libs.push(e.name.clone());
            if start % 4096 != 0 {
                report.misaligned_native_libs.push(e.name.clone());
            }
        }
    }
    Ok(report)
}

fn lp(bytes: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(4 + bytes.len());
    put_u32(&mut out, bytes.len() as u32);
    out.extend_from_slice(bytes);
    out
}

/// Remove an existing APK Signing Block if present, restoring a plain ZIP.
pub fn strip_signing_block(data: &[u8]) -> Result<Vec<u8>> {
    let eocd = find_eocd(data)?;
    if eocd.cd_offset < 32 {
        return Ok(data.to_vec());
    }
    let magic_pos = eocd.cd_offset - 16;
    if &data[magic_pos..eocd.cd_offset] != b"APK Sig Block 42" {
        return Ok(data.to_vec());
    }
    // Footer: uint64 size at magic_pos-8, size excludes leading size field.
    let footer_size = u64_at(data, magic_pos - 8)? as usize;
    let total = footer_size + 8;
    if total > eocd.cd_offset {
        return Err(KsError::new("corrupt APK Signing Block size"));
    }
    let block_start = eocd.cd_offset - total;
    let header_size = u64_at(data, block_start)? as usize;
    if header_size != footer_size {
        return Err(KsError::new("corrupt APK Signing Block header/footer mismatch"));
    }
    let mut out = Vec::with_capacity(data.len() - total);
    out.extend_from_slice(&data[..block_start]);
    out.extend_from_slice(&data[eocd.cd_offset..]);
    // patch EOCD cd offset
    let new_eocd_off = block_start + (eocd.eocd_offset - eocd.cd_offset);
    if new_eocd_off + 22 > out.len() {
        return Err(KsError::new("corrupt EOCD after stripping signing block"));
    }
    let bytes = (block_start as u32).to_le_bytes();
    out[new_eocd_off + 16..new_eocd_off + 20].copy_from_slice(&bytes);
    Ok(out)
}

/// Compute the APK v2 content digest over an unsigned ZIP (no signing block).
pub fn v2_content_digest(unsigned_zip: &[u8]) -> Result<[u8; 32]> {
    let eocd = find_eocd(unsigned_zip)?;
    if eocd.cd_offset + eocd.cd_size > eocd.eocd_offset {
        return Err(KsError::new("invalid EOCD offsets for signing"));
    }
    let section1 = &unsigned_zip[..eocd.cd_offset];
    let section2 = &unsigned_zip[eocd.cd_offset..eocd.cd_offset + eocd.cd_size];
    let mut eocd_bytes = unsigned_zip[eocd.eocd_offset..].to_vec();
    if eocd_bytes.len() < 22 {
        return Err(KsError::new("truncated EOCD"));
    }
    eocd_bytes[16..20].copy_from_slice(&(eocd.cd_offset as u32).to_le_bytes());
    let section3 = &eocd_bytes[..];
    let chunk_size = 1024 * 1024;
    let mut chunk_digests: Vec<[u8; 32]> = Vec::new();
    for section in [section1, section2, section3] {
        let mut offset = 0;
        if section.is_empty() {
            continue;
        }
        while offset < section.len() {
            let end = (offset + chunk_size).min(section.len());
            let chunk = &section[offset..end];
            let mut h = Sha256::new();
            h.update([0xa5]);
            h.update((chunk.len() as u32).to_le_bytes());
            h.update(chunk);
            let d = h.finalize();
            let mut arr = [0u8; 32];
            arr.copy_from_slice(&d);
            chunk_digests.push(arr);
            offset = end;
        }
    }
    let mut h = Sha256::new();
    h.update([0x5a]);
    h.update((chunk_digests.len() as u32).to_le_bytes());
    for d in &chunk_digests {
        h.update(d);
    }
    let final_d = h.finalize();
    let mut out = [0u8; 32];
    out.copy_from_slice(&final_d);
    Ok(out)
}

/// Sign an aligned unsigned APK with APK Signature Scheme v2 using one key entry.
/// Any existing signing block is stripped first; the output is a new signed APK.
pub fn sign_apk_v2(aligned_apk: &[u8], entry: &KeyEntry) -> Result<Vec<u8>> {
    let unsigned = strip_signing_block(aligned_apk)?;
    // Ensure signatures over zip entries remain stable; must not contain signing block.
    let private = entry_private(entry)?;
    let cert_der = entry_cert(entry)?;
    let _ = certificate_info(&cert_der)?;
    let pub_key = RsaPublicKey::from(&private);
    let spki = rsa::pkcs8::EncodePublicKey::to_public_key_der(&pub_key)
        .map_err(|e| KsError::new(format!("SPKI encoding failed: {e}")))?;
    let digest = v2_content_digest(&unsigned)?;

    // digests sequence
    let mut digest_item = Vec::new();
    put_u32(&mut digest_item, ALG_RSA_PKCS1_SHA256);
    digest_item.extend_from_slice(&lp(&digest));
    let digests_seq = lp(&lp(&digest_item));
    let certs_seq = lp(&lp(&cert_der));
    let mut signed_data_content = Vec::new();
    signed_data_content.extend_from_slice(&digests_seq);
    signed_data_content.extend_from_slice(&certs_seq);
    // Additional attributes: empty length-prefixed sequence.
    put_u32(&mut signed_data_content, 0);

    let data_digest = Sha256::digest(&signed_data_content);
    let signature = private
        .sign(Pkcs1v15Sign::new::<Sha256>(), &data_digest)
        .map_err(|e| KsError::new(format!("APK signing failed: {e}")))?;
    let mut sig_item = Vec::new();
    put_u32(&mut sig_item, ALG_RSA_PKCS1_SHA256);
    sig_item.extend_from_slice(&lp(&signature));
    let signatures_seq = lp(&lp(&sig_item));

    let mut signer = Vec::new();
    signer.extend_from_slice(&lp(&signed_data_content));
    signer.extend_from_slice(&signatures_seq);
    signer.extend_from_slice(&lp(spki.as_bytes()));

    // v2 block value = length-prefixed sequence of length-prefixed signers.
    let block_value = lp(&lp(&signer));

    // Build APK Signing Block pair
    let mut pair = Vec::new();
    put_u32(&mut pair, V2_BLOCK_ID);
    pair.extend_from_slice(&block_value);
    let mut pairs = Vec::new();
    put_u64(&mut pairs, pair.len() as u64);
    pairs.extend_from_slice(&pair);
    let size_field = pairs.len() as u64 + 8 + 16;
    let mut block = Vec::new();
    put_u64(&mut block, size_field);
    block.extend_from_slice(&pairs);
    put_u64(&mut block, size_field);
    block.extend_from_slice(b"APK Sig Block 42");

    insert_block_before_cd(&unsigned, &block)
}

#[derive(Clone, Debug)]
pub struct SignerVerifyInfo {
    pub subject: String,
    pub issuer: String,
    pub key_bits: usize,
    pub fingerprint: String,
    pub not_before: i64,
    pub not_after: i64,
    pub algorithms: Vec<String>,
    pub signature_ok: bool,
    pub digest_ok: bool,
    pub cert_der: Vec<u8>,
}

#[derive(Clone, Debug, Default)]
pub struct ApkVerification {
    pub signing_block_present: bool,
    pub v2_verified: bool,
    pub signers: Vec<SignerVerifyInfo>,
    pub issues: Vec<String>,
}

impl ApkVerification {
    pub fn summary_ok(&self) -> bool {
        self.v2_verified && self.issues.is_empty()
    }
}

pub fn verify_apk_v2(data: &[u8]) -> Result<ApkVerification> {
    let mut result = ApkVerification::default();
    let eocd = match find_eocd(data) {
        Ok(v) => v,
        Err(e) => {
            result.issues.push(e.to_string());
            return Ok(result);
        }
    };
    if eocd.cd_offset < 32 {
        result.issues.push("no APK Signing Block found (only ZIP structure detected)".into());
        return Ok(result);
    }
    let magic_pos = eocd.cd_offset - 16;
    if &data[magic_pos..eocd.cd_offset] != b"APK Sig Block 42" {
        result.issues.push("no APK Signing Block found; v2 verification unavailable".into());
        return Ok(result);
    }
    result.signing_block_present = true;
    let footer_size = u64_at(data, magic_pos - 8)? as usize;
    let total = footer_size + 8;
    if total > eocd.cd_offset {
        return Err(KsError::new("invalid APK Signing Block size"));
    }
    let block_start = eocd.cd_offset - total;
    let pairs_start = block_start + 8;
    let pairs_end = magic_pos - 8;
    let mut p = pairs_start;
    let mut v2_value: Option<&[u8]> = None;
    while p + 12 <= pairs_end {
        let pair_len = u64_at(data, p)? as usize;
        p += 8;
        if pair_len < 4 || p + pair_len > pairs_end {
            result.issues.push("malformed APK Signing Block pair".into());
            break;
        }
        let id = u32_at(data, p)?;
        let value = &data[p + 4..p + pair_len];
        if id == V2_BLOCK_ID {
            v2_value = Some(value);
        }
        p += pair_len;
    }
    let Some(v2_value) = v2_value else {
        result.issues.push("APK Signing Block has no v2 signature".into());
        return Ok(result);
    };
    // Build sections with EOCD cd offset patched to block_start.
    let mut eocd_bytes = data[eocd.eocd_offset..].to_vec();
    eocd_bytes[16..20].copy_from_slice(&(block_start as u32).to_le_bytes());
    let section1 = &data[..block_start];
    let section2 = &data[eocd.cd_offset..eocd.cd_offset + eocd.cd_size];
    let computed_digest = digest_sections(section1, section2, &eocd_bytes)?;

    // parse v2 value: lp(signers) -> inside length-prefixed signers seq
    let mut pos = 0usize;
    let signers_container = read_lp(v2_value, &mut pos)?;
    let mut spos = 0usize;
    let mut all_ok = true;
    while spos < signers_container.len() {
        let signer = read_lp(signers_container, &mut spos)?;
        match verify_signer(signer, &computed_digest) {
            Ok(info) => {
                if !(info.signature_ok && info.digest_ok) {
                    all_ok = false;
                }
                result.signers.push(info);
            }
            Err(e) => {
                all_ok = false;
                result.issues.push(format!("signer verification failed: {e}"));
            }
        }
    }
    if result.signers.is_empty() {
        result.issues.push("no signers in v2 block".into());
    }
    result.v2_verified = all_ok && !result.signers.is_empty();
    Ok(result)
}

fn digest_sections(section1: &[u8], section2: &[u8], section3: &[u8]) -> Result<[u8; 32]> {
    let chunk_size = 1024 * 1024;
    let mut chunk_digests = Vec::new();
    for section in [section1, section2, section3] {
        if section.is_empty() {
            continue;
        }
        let mut offset = 0;
        while offset < section.len() {
            let end = (offset + chunk_size).min(section.len());
            let chunk = &section[offset..end];
            let mut h = Sha256::new();
            h.update([0xa5]);
            h.update((chunk.len() as u32).to_le_bytes());
            h.update(chunk);
            let d = h.finalize();
            let mut arr = [0u8; 32];
            arr.copy_from_slice(&d);
            chunk_digests.push(arr);
            offset = end;
        }
    }
    let mut h = Sha256::new();
    h.update([0x5a]);
    h.update((chunk_digests.len() as u32).to_le_bytes());
    for d in &chunk_digests {
        h.update(d);
    }
    let d = h.finalize();
    let mut out = [0u8; 32];
    out.copy_from_slice(&d);
    Ok(out)
}

fn read_lp<'a>(data: &'a [u8], pos: &mut usize) -> Result<&'a [u8]> {
    if *pos + 4 > data.len() {
        return Err(KsError::new("truncated length-prefixed field"));
    }
    let len = u32::from_le_bytes([data[*pos], data[*pos + 1], data[*pos + 2], data[*pos + 3]]) as usize;
    *pos += 4;
    let end = pos.checked_add(len).ok_or_else(|| KsError::new("length overflow"))?;
    if end > data.len() {
        return Err(KsError::new("length-prefixed field extends past end"));
    }
    let slice = &data[*pos..end];
    *pos = end;
    Ok(slice)
}

fn verify_signer(signer: &[u8], computed_digest: &[u8; 32]) -> Result<SignerVerifyInfo> {
    let mut pos = 0;
    let signed_data = read_lp(signer, &mut pos)?;
    let signatures = read_lp(signer, &mut pos)?;
    let public_key = read_lp(signer, &mut pos)?;
    let mut dpos = 0;
    let digests = read_lp(signed_data, &mut dpos)?;
    let certs = read_lp(signed_data, &mut dpos)?;
    // parse digests
    let mut digest_ok = false;
    let mut dp = 0;
    while dp < digests.len() {
        let item = read_lp(digests, &mut dp)?;
        if item.len() < 4 {
            continue;
        }
        let alg = u32::from_le_bytes([item[0], item[1], item[2], item[3]]);
        let mut ip = 4;
        if let Ok(digest_bytes) = read_lp(item, &mut ip) {
            if alg == ALG_RSA_PKCS1_SHA256 && digest_bytes == computed_digest {
                digest_ok = true;
            }
        }
    }
    // parse certificates
    let mut cert_der = Vec::new();
    let mut cp = 0;
    if cp < certs.len() {
        let first = read_lp(certs, &mut cp)?;
        cert_der = first.to_vec();
    }
    if cert_der.is_empty() {
        return Err(KsError::new("no certificate in signer"));
    }
    let cert_info = certificate_info(&cert_der)?;
    let cert_pub = public_key_from_cert(&cert_der)?;
    // Signatures
    let mut sig_ok = false;
    let mut algorithms = Vec::new();
    let mut sp = 0;
    while sp < signatures.len() {
        let item = read_lp(signatures, &mut sp)?;
        if item.len() < 4 {
            continue;
        }
        let alg = u32::from_le_bytes([item[0], item[1], item[2], item[3]]);
        algorithms.push(alg_label(alg).to_string());
        if alg == ALG_RSA_PKCS1_SHA256 {
            let mut ip = 4;
            if let Ok(signature) = read_lp(item, &mut ip) {
                let digest = Sha256::digest(signed_data);
                if cert_pub
                    .verify(Pkcs1v15Sign::new::<Sha256>(), &digest, signature)
                    .is_ok()
                {
                    sig_ok = true;
                }
            }
        }
    }
    // Public key bytes in signer must match certificate public key.
    let signer_pub = parse_spki_rsa_from_der(public_key)?;
    let key_matches = signer_pub.n() == cert_pub.n() && signer_pub.e() == cert_pub.e();
    if !key_matches {
        return Err(KsError::new("signer public key does not match certificate"));
    }
    Ok(SignerVerifyInfo {
        subject: cert_info.subject,
        issuer: cert_info.issuer,
        key_bits: cert_info.key_bits,
        fingerprint: cert_info.sha256_fingerprint,
        not_before: cert_info.not_before,
        not_after: cert_info.not_after,
        algorithms,
        signature_ok: sig_ok,
        digest_ok,
        cert_der,
    })
}

fn public_key_from_cert(cert_der: &[u8]) -> Result<RsaPublicKey> {
    let mut pos = 0;
    let cert = read_tlv(cert_der, &mut pos)?;
    let fields = parse_children(cert.content)?;
    let tbs = &fields[0];
    let tfields = parse_children(tbs.content)?;
    let mut idx = 0;
    if tfields.first().map(|f| f.tag == 0xa0).unwrap_or(false) {
        idx = 1;
    }
    let spki = &tfields[idx + 5];
    parse_spki_rsa(spki.content)
}

fn parse_spki_rsa_from_der(spki_der: &[u8]) -> Result<RsaPublicKey> {
    let mut pos = 0;
    let tl = read_tlv(spki_der, &mut pos)?;
    parse_spki_rsa(tl.content)
}

fn alg_label(alg: u32) -> &'static str {
    match alg {
        0x0101 => "RSA-PSS-SHA256",
        0x0102 => "RSA-PSS-SHA512",
        0x0103 => "RSA-PKCS1-SHA256",
        0x0104 => "RSA-PKCS1-SHA512",
        0x0201 => "ECDSA-SHA256",
        0x0202 => "ECDSA-SHA512",
        0x0301 => "DSA-SHA256",
        _ => "Unknown",
    }
}

pub fn format_cert_info(info: &CertificateInfo) -> Vec<String> {
    vec![
        format!("Subject: {}", info.subject),
        format!("Issuer: {}", info.issuer),
        format!("Serial: {}", info.serial_hex),
        format!("Validity: {} — {}", format_x509_time(info.not_before), format_x509_time(info.not_after)),
        format!("Public key: RSA {} bits", info.key_bits),
        format!("SHA-256 fingerprint: {}", info.sha256_fingerprint),
        format!("Self-issued: {}", info.self_issued),
    ]
}

pub fn describe_verification(v: &ApkVerification) -> Vec<String> {
    let mut lines = Vec::new();
    lines.push(format!("Signing block present: {}", v.signing_block_present));
    lines.push(format!("APK Signature Scheme v2 verified: {}", v.v2_verified));
    for (i, s) in v.signers.iter().enumerate() {
        lines.push(format!("Signer {}: {}", i + 1, s.subject));
        lines.push(format!("  Certificate SHA-256: {}", s.fingerprint));
        lines.push(format!("  Key: RSA {} bits, valid {} — {}", s.key_bits, format_x509_time(s.not_before), format_x509_time(s.not_after)));
        lines.push(format!("  Algorithms: {}", s.algorithms.join(", ")));
        lines.push(format!("  Signature valid: {}", s.signature_ok));
        lines.push(format!("  Content digest valid: {}", s.digest_ok));
    }
    for issue in &v.issues {
        lines.push(format!("Issue: {issue}"));
    }
    lines
}

/// Simple hex helpers used by tests for verifying block presence.
pub fn has_signing_block(data: &[u8]) -> bool {
    if let Ok(eocd) = find_eocd(data) {
        eocd.cd_offset >= 16 && &data[eocd.cd_offset - 16..eocd.cd_offset] == b"APK Sig Block 42"
    } else {
        false
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engines::zip::ZipWriteEntry;
    use tempfile::tempdir;

    #[test]
    fn keystore_and_apk_signing_roundtrip() {
        let dir = tempdir().unwrap();
        let ks_path = dir.path().join("test.ks");
        let entry = create_keystore(&ks_path, "s3cret-pass", "release", "KS Test Signer", 2048, 3650).unwrap();
        let store = unlock_keystore(&ks_path, "s3cret-pass").unwrap();
        assert_eq!(store.aliases(), vec!["release".to_string()]);
        assert!(unlock_keystore(&ks_path, "wrong-pass").is_err());
        let info = certificate_info(&unb64(&entry.cert_der).unwrap()).unwrap();
        assert!(info.subject.contains("CN=KS Test Signer"));
        assert_eq!(info.key_bits, 2048);
        assert!(info.self_issued);

        let raw = write_zip(
            &[
                ZipWriteEntry::file("AndroidManifest.xml", b"manifest-placeholder".to_vec()),
                ZipWriteEntry::file("classes.dex", b"dex-placeholder".to_vec()),
                ZipWriteEntry::stored("lib/arm64-v8a/libdemo.so", vec![0x7fu8; 300]).with_align(4096),
            ],
            &[],
        )
        .unwrap();
        let aligned = zipalign_apk(&raw).unwrap();
        let report = alignment_report(&aligned).unwrap();
        assert!(report.unaligned_entries.is_empty());
        assert!(report.misaligned_native_libs.is_empty());
        let signed = sign_apk_v2(&aligned, &entry).unwrap();
        assert!(has_signing_block(&signed));
        let verified = verify_apk_v2(&signed).unwrap();
        assert!(verified.v2_verified, "{:?}", verified.issues);
        assert_eq!(verified.signers.len(), 1);
        assert!(verified.signers[0].signature_ok && verified.signers[0].digest_ok);
        // Modifying a signed byte invalidates the digest.
        let mut tampered = signed.clone();
        tampered[10] ^= 0xff;
        let bad = verify_apk_v2(&tampered).unwrap();
        assert!(!bad.v2_verified);
        // Stripping and re-signing works.
        let stripped = strip_signing_block(&signed).unwrap();
        assert!(!has_signing_block(&stripped));
        let signed_again = sign_apk_v2(&stripped, &entry).unwrap();
        assert!(verify_apk_v2(&signed_again).unwrap().v2_verified);
        if let Ok(dir_env) = std::env::var("KS_SIGN_TEST_OUT") {
            let _ = fs::write(std::path::Path::new(&dir_env).join("signed-test.apk"), &signed);
        }
    }
}


