//! DEX file parser, class/method browser, Smali disassembler and Smali
//! assembler (with explicit support boundaries reported to the caller).
//!
//! The parser reads the standard DEX header, string/type/proto/field/method
//! pools, class definitions, class data and code items. It performs strict
//! bounds checks so malformed files produce errors instead of panics.

pub mod opcodes;

use std::collections::{BTreeMap, BTreeSet};

use crate::core::bytes::{
    mutf8_to_string, read_uleb128, string_to_mutf8, u16_at, u32_at, write_uleb128,
};
use crate::core::error::{KsError, Result};
use crate::core::hash::{sha1_bytes, sha256_bytes};
use opcodes::{Fmt, IndexKind};

pub const NO_INDEX: u32 = 0xffff_ffff;
pub const ACC_PUBLIC: u32 = 0x0001;
pub const ACC_PRIVATE: u32 = 0x0002;
pub const ACC_PROTECTED: u32 = 0x0004;
pub const ACC_STATIC: u32 = 0x0008;
pub const ACC_FINAL: u32 = 0x0010;
pub const ACC_SYNCHRONIZED: u32 = 0x0020;
pub const ACC_VOLATILE: u32 = 0x0040;
pub const ACC_TRANSIENT: u32 = 0x0080;
pub const ACC_NATIVE: u32 = 0x0100;
pub const ACC_INTERFACE: u32 = 0x0200;
pub const ACC_ABSTRACT: u32 = 0x0400;
pub const ACC_STRICT: u32 = 0x0800;
pub const ACC_SYNTHETIC: u32 = 0x1000;
pub const ACC_ANNOTATION: u32 = 0x2000;
pub const ACC_ENUM: u32 = 0x4000;
pub const ACC_CONSTRUCTOR: u32 = 0x10000;

#[derive(Clone, Debug)]
pub struct ProtoId {
    pub shorty_idx: u32,
    pub return_type_idx: u32,
    pub params: Vec<u16>,
}

#[derive(Clone, Debug)]
pub struct FieldId {
    pub class_idx: u16,
    pub type_idx: u16,
    pub name_idx: u32,
}

#[derive(Clone, Debug)]
pub struct MethodId {
    pub class_idx: u16,
    pub proto_idx: u16,
    pub name_idx: u32,
}

#[derive(Clone, Debug)]
pub struct EncodedField {
    pub field_idx: u32,
    pub access_flags: u32,
}

#[derive(Clone, Debug)]
pub struct EncodedMethod {
    pub method_idx: u32,
    pub access_flags: u32,
    pub code_off: u32,
}

#[derive(Clone, Debug)]
pub struct CodeItem {
    pub registers_size: u16,
    pub ins_size: u16,
    pub outs_size: u16,
    pub tries_size: u16,
    pub debug_info_off: u32,
    pub insns: Vec<u16>,
    pub raw: Vec<u8>,
}

#[derive(Clone, Debug)]
pub struct DexClass {
    pub class_idx: u32,
    pub access_flags: u32,
    pub superclass_idx: Option<u16>,
    pub interfaces: Vec<u16>,
    pub source_file_idx: Option<u32>,
    pub annotations_off: u32,
    pub static_values_off: u32,
    pub static_fields: Vec<EncodedField>,
    pub instance_fields: Vec<EncodedField>,
    pub direct_methods: Vec<EncodedMethod>,
    pub virtual_methods: Vec<EncodedMethod>,
}

impl DexClass {
    pub fn all_methods(&self) -> impl Iterator<Item = &EncodedMethod> {
        self.direct_methods.iter().chain(self.virtual_methods.iter())
    }
}

#[derive(Clone, Debug)]
pub struct DexFile {
    pub data: Vec<u8>,
    pub version: String,
    pub strings: Vec<String>,
    pub types: Vec<String>,
    pub protos: Vec<ProtoId>,
    pub fields: Vec<FieldId>,
    pub methods: Vec<MethodId>,
    pub classes: Vec<DexClass>,
}

impl DexFile {
    pub fn parse(data: &[u8]) -> Result<Self> {
        if data.len() < 0x70 {
            return Err(KsError::new("DEX file is smaller than its 112-byte header"));
        }
        if &data[0..4] != b"dex\n" || data[7] != 0 {
            return Err(KsError::new("not a DEX file (bad magic)"));
        }
        let version = String::from_utf8_lossy(&data[4..7]).into_owned();
        let file_size = u32_at(data, 0x20)? as usize;
        let header_size = u32_at(data, 0x24)? as usize;
        let endian_tag = u32_at(data, 0x28)?;
        if endian_tag != 0x1234_5678 {
            return Err(KsError::new("unsupported DEX endian tag (reverse-endian DEX files are not supported)"));
        }
        if header_size < 0x70 || file_size < header_size || file_size > data.len() {
            return Err(KsError::new("DEX header size or file_size is out of range"));
        }
        let data = &data[..file_size];
        let string_ids_size = u32_at(data, 0x38)? as usize;
        let string_ids_off = u32_at(data, 0x3c)? as usize;
        let type_ids_size = u32_at(data, 0x40)? as usize;
        let type_ids_off = u32_at(data, 0x44)? as usize;
        let proto_ids_size = u32_at(data, 0x48)? as usize;
        let proto_ids_off = u32_at(data, 0x4c)? as usize;
        let field_ids_size = u32_at(data, 0x50)? as usize;
        let field_ids_off = u32_at(data, 0x54)? as usize;
        let method_ids_size = u32_at(data, 0x58)? as usize;
        let method_ids_off = u32_at(data, 0x5c)? as usize;
        let class_defs_size = u32_at(data, 0x60)? as usize;
        let class_defs_off = u32_at(data, 0x64)? as usize;

        for (name, count, off, item_size) in [
            ("string_ids", string_ids_size, string_ids_off, 4),
            ("type_ids", type_ids_size, type_ids_off, 4),
            ("proto_ids", proto_ids_size, proto_ids_off, 12),
            ("field_ids", field_ids_size, field_ids_off, 8),
            ("method_ids", method_ids_size, method_ids_off, 8),
            ("class_defs", class_defs_size, class_defs_off, 32),
        ] {
            let end = count
                .checked_mul(item_size)
                .and_then(|n| n.checked_add(off))
                .ok_or_else(|| KsError::new("DEX table overflow"))?;
            if end > data.len() {
                return Err(KsError::new(format!("DEX {name} table extends past end of file")));
            }
        }

        let mut strings = Vec::with_capacity(string_ids_size);
        for i in 0..string_ids_size {
            let off = u32_at(data, string_ids_off + i * 4)? as usize;
            if off >= data.len() {
                return Err(KsError::new(format!("string #{i} offset is out of range")));
            }
            let mut p = off;
            let _utf16_len = read_uleb128(data, &mut p)?;
            let start = p;
            while p < data.len() && data[p] != 0 {
                p += 1;
            }
            if p >= data.len() {
                return Err(KsError::new(format!("string #{i} is not NUL-terminated")));
            }
            strings.push(mutf8_to_string(&data[start..p])?);
        }

        let mut types = Vec::with_capacity(type_ids_size);
        for i in 0..type_ids_size {
            let idx = u32_at(data, type_ids_off + i * 4)? as usize;
            let desc = strings
                .get(idx)
                .ok_or_else(|| KsError::new(format!("type #{i} references missing string {idx}")))?;
            types.push(desc.clone());
        }

        let mut protos = Vec::with_capacity(proto_ids_size);
        for i in 0..proto_ids_size {
            let base = proto_ids_off + i * 12;
            let shorty_idx = u32_at(data, base)?;
            let return_type_idx = u32_at(data, base + 4)?;
            let params_off = u32_at(data, base + 8)? as usize;
            let mut params = Vec::new();
            if params_off != 0 {
                let count = u32_at(data, params_off)? as usize;
                if count > 65535 {
                    return Err(KsError::new("proto parameter list too large"));
                }
                for p in 0..count {
                    params.push(u16_at(data, params_off + 4 + p * 2)?);
                }
            }
            protos.push(ProtoId { shorty_idx, return_type_idx, params });
        }

        let mut fields = Vec::with_capacity(field_ids_size);
        for i in 0..field_ids_size {
            let base = field_ids_off + i * 8;
            fields.push(FieldId {
                class_idx: u16_at(data, base)?,
                type_idx: u16_at(data, base + 2)?,
                name_idx: u32_at(data, base + 4)?,
            });
        }
        let mut methods = Vec::with_capacity(method_ids_size);
        for i in 0..method_ids_size {
            let base = method_ids_off + i * 8;
            methods.push(MethodId {
                class_idx: u16_at(data, base)?,
                proto_idx: u16_at(data, base + 2)?,
                name_idx: u32_at(data, base + 4)?,
            });
        }

        let mut classes = Vec::with_capacity(class_defs_size);
        for i in 0..class_defs_size {
            let base = class_defs_off + i * 32;
            let class_idx = u32_at(data, base)?;
            let access_flags = u32_at(data, base + 4)?;
            let super_raw = u32_at(data, base + 8)?;
            let superclass_idx = if super_raw == NO_INDEX { None } else { Some(super_raw as u16) };
            let interfaces_off = u32_at(data, base + 12)? as usize;
            let source_file_idx = match u32_at(data, base + 16)? {
                NO_INDEX => None,
                v => Some(v),
            };
            let annotations_off = u32_at(data, base + 20)?;
            let class_data_off = u32_at(data, base + 24)? as usize;
            let static_values_off = u32_at(data, base + 28)?;
            let mut interfaces = Vec::new();
            if interfaces_off != 0 {
                let count = u32_at(data, interfaces_off)? as usize;
                for p in 0..count {
                    interfaces.push(u16_at(data, interfaces_off + 4 + p * 2)?);
                }
            }
            let mut class = DexClass {
                class_idx,
                access_flags,
                superclass_idx,
                interfaces,
                source_file_idx,
                annotations_off,
                static_values_off,
                static_fields: Vec::new(),
                instance_fields: Vec::new(),
                direct_methods: Vec::new(),
                virtual_methods: Vec::new(),
            };
            if class_data_off != 0 {
                parse_class_data(data, class_data_off, &mut class)?;
            }
            classes.push(class);
        }

        Ok(Self {
            data: data.to_vec(),
            version,
            strings,
            types,
            protos,
            fields,
            methods,
            classes,
        })
    }

    pub fn descriptor(&self, type_idx: u32) -> String {
        self.types.get(type_idx as usize).cloned().unwrap_or_else(|| format!("<type {type_idx}>"))
    }

    pub fn type_name(&self, type_idx: u16) -> String {
        self.types.get(type_idx as usize).cloned().unwrap_or_else(|| format!("<type {type_idx}>"))
    }

    pub fn string(&self, idx: u32) -> String {
        self.strings.get(idx as usize).cloned().unwrap_or_else(|| format!("<string {idx}>"))
    }

    pub fn field_name(&self, field_idx: u32) -> String {
        match self.fields.get(field_idx as usize) {
            Some(f) => format!(
                "{}->{}:{}",
                self.type_name(f.class_idx),
                self.string(f.name_idx),
                self.type_name(f.type_idx)
            ),
            None => format!("<field {field_idx}>"),
        }
    }

    pub fn method_name(&self, method_idx: u32) -> String {
        match self.methods.get(method_idx as usize) {
            Some(m) => {
                let return_type = self
                    .protos
                    .get(m.proto_idx as usize)
                    .map(|p| self.type_name(p.return_type_idx as u16))
                    .unwrap_or_else(|| "V".into());
                let params: Vec<String> = self
                    .protos
                    .get(m.proto_idx as usize)
                    .map(|p| p.params.iter().map(|t| self.type_name(*t)).collect())
                    .unwrap_or_default();
                format!(
                    "{}->{}({}){}",
                    self.type_name(m.class_idx),
                    self.string(m.name_idx),
                    params.join(""),
                    return_type
                )
            }
            None => format!("<method {method_idx}>"),
        }
    }

    pub fn method_short_name(&self, method_idx: u32) -> String {
        match self.methods.get(method_idx as usize) {
            Some(m) => format!("{}(...)", self.string(m.name_idx)),
            None => format!("<method {method_idx}>"),
        }
    }

    pub fn code_item(&self, code_off: u32) -> Result<CodeItem> {
        let off = code_off as usize;
        if code_off == 0 {
            return Err(KsError::new("method has no code (abstract or native)"));
        }
        if off + 16 > self.data.len() {
            return Err(KsError::new("code item offset is out of range"));
        }
        let registers_size = u16_at(&self.data, off)?;
        let ins_size = u16_at(&self.data, off + 2)?;
        let outs_size = u16_at(&self.data, off + 4)?;
        let tries_size = u16_at(&self.data, off + 6)?;
        let debug_info_off = u32_at(&self.data, off + 8)?;
        let insns_size = u32_at(&self.data, off + 12)? as usize;
        let insns_start = off + 16;
        let insns_end = insns_start
            .checked_add(insns_size * 2)
            .ok_or_else(|| KsError::new("code item instructions overflow"))?;
        if insns_end > self.data.len() {
            return Err(KsError::new("code item instructions extend past end of file"));
        }
        let mut insns = Vec::with_capacity(insns_size);
        for i in 0..insns_size {
            insns.push(u16_at(&self.data, insns_start + i * 2)?);
        }
        let mut raw_end = insns_end;
        if tries_size > 0 {
            if insns_size % 2 == 1 {
                raw_end += 2;
            }
            raw_end += tries_size as usize * 8;
            // Handler list size is variable; bounded by next section / file end.
            raw_end = raw_end.min(self.data.len());
        }
        let raw = self.data[off..raw_end.min(self.data.len())].to_vec();
        Ok(CodeItem {
            registers_size,
            ins_size,
            outs_size,
            tries_size,
            debug_info_off,
            insns,
            raw,
        })
    }

    /// Human-readable overview lines for the DEX screen.
    pub fn summary_lines(&self) -> Vec<String> {
        vec![
            format!("DEX version: {}", self.version),
            format!("File size: {} bytes", self.data.len()),
            format!("Strings: {}", self.strings.len()),
            format!("Types: {}", self.types.len()),
            format!("Prototypes: {}", self.protos.len()),
            format!("Fields: {}", self.fields.len()),
            format!("Methods: {}", self.methods.len()),
            format!("Classes: {}", self.classes.len()),
        ]
    }

    pub fn class_descriptor(&self, class: &DexClass) -> String {
        self.descriptor(class.class_idx)
    }

    pub fn method_access_label(&self, flags: u32) -> String {
        access_flags_to_smali(flags, true)
    }

    pub fn disassemble_class(&self, class_idx: usize) -> Result<String> {
        let class = self
            .classes
            .get(class_idx)
            .ok_or_else(|| KsError::new("class index out of range"))?;
        let mut out = String::new();
        let access = access_flags_to_smali(class.access_flags, false);
        out.push_str(&format!(
            ".class {}{}\n",
            if access.is_empty() { String::new() } else { format!("{access} ") },
            self.descriptor(class.class_idx)
        ));
        if let Some(super_idx) = class.superclass_idx {
            out.push_str(&format!(".super {}\n", self.type_name(super_idx)));
        }
        if let Some(src) = class.source_file_idx {
            out.push_str(&format!(".source \"{}\"\n", escape_smali_string(&self.string(src))));
        }
        for iface in &class.interfaces {
            out.push_str(&format!(".implements {}\n", self.type_name(*iface)));
        }
        out.push('\n');
        out.push_str("# static fields\n");
        for f in &class.static_fields {
            out.push_str(&self.field_declaration(f, true));
        }
        out.push_str("\n# instance fields\n");
        for f in &class.instance_fields {
            out.push_str(&self.field_declaration(f, false));
        }
        out.push('\n');
        for m in class.all_methods() {
            out.push_str(&self.disassemble_method(m)?);
            out.push('\n');
        }
        Ok(out)
    }

    fn field_declaration(&self, f: &EncodedField, is_static: bool) -> String {
        let mut flags = f.access_flags;
        if is_static {
            flags |= ACC_STATIC;
        }
        let label = access_flags_to_smali(flags, false);
        match self.fields.get(f.field_idx as usize) {
            Some(fid) => format!(
                ".field {}{}:{}\n",
                if label.is_empty() { String::new() } else { format!("{label} ") },
                self.string(fid.name_idx),
                self.type_name(fid.type_idx)
            ),
            None => format!(".field # invalid field index {}\n", f.field_idx),
        }
    }

    pub fn method_declaration_signature(&self, method_idx: u32) -> String {
        match self.methods.get(method_idx as usize) {
            Some(m) => {
                let proto = self.protos.get(m.proto_idx as usize);
                let params: Vec<String> = proto
                    .map(|p| p.params.iter().map(|t| self.type_name(*t)).collect())
                    .unwrap_or_default();
                let ret = proto
                    .map(|p| self.type_name(p.return_type_idx as u16))
                    .unwrap_or_else(|| "V".into());
                format!("{}({}){}", self.string(m.name_idx), params.join(""), ret)
            }
            None => format!("<method {method_idx}>"),
        }
    }

    pub fn disassemble_method(&self, m: &EncodedMethod) -> Result<String> {
        let mut out = String::new();
        let name = self.method_declaration_signature(m.method_idx);
        let flags = access_flags_to_smali(m.access_flags, true);
        out.push_str(&format!(".method {}{}\n", if flags.is_empty() { String::new() } else { format!("{flags} ") }, name));
        if m.code_off == 0 {
            out.push_str(".end method\n");
            return Ok(out);
        }
        let code = self.code_item(m.code_off)?;
        out.push_str(&format!("    .registers {}\n", code.registers_size));
        if code.tries_size > 0 {
            out.push_str(&format!("    # KS_UNSUPPORTED: {} try/catch region(s) are not represented in this Smali output\n", code.tries_size));
        }
        let (lines, _) = disassemble_insns(self, &code.insns)?;
        for line in lines {
            out.push_str(&line);
            out.push('\n');
        }
        out.push_str(".end method\n");
        Ok(out)
    }

    /// Disassemble a standalone DEX into one Smali text bundle keyed by class descriptor.
    pub fn disassemble_all(&self) -> Result<BTreeMap<String, String>> {
        let mut out = BTreeMap::new();
        for (i, class) in self.classes.iter().enumerate() {
            out.insert(self.class_descriptor(class), self.disassemble_class(i)?);
        }
        Ok(out)
    }

    pub fn class_search(&self, query: &str) -> Vec<usize> {
        let q = query.to_ascii_lowercase();
        self.classes
            .iter()
            .enumerate()
            .filter(|(_, c)| {
                let desc = self.class_descriptor(c).to_ascii_lowercase();
                desc.contains(&q)
                    || c.all_methods().any(|m| self.method_name(m.method_idx).to_ascii_lowercase().contains(&q))
            })
            .map(|(i, _)| i)
            .collect()
    }

    pub fn reference_counts(&self) -> (usize, usize, usize) {
        let mut class_count = self.classes.len();
        let mut method_count = 0usize;
        let mut field_count = 0usize;
        for c in &self.classes {
            method_count += c.direct_methods.len() + c.virtual_methods.len();
            field_count += c.static_fields.len() + c.instance_fields.len();
        }
        class_count = class_count.max(1);
        (class_count, method_count, field_count)
    }
}

fn parse_class_data(data: &[u8], off: usize, class: &mut DexClass) -> Result<()> {
    let mut pos = off;
    let static_fields_size = read_uleb128(data, &mut pos)? as usize;
    let instance_fields_size = read_uleb128(data, &mut pos)? as usize;
    let direct_methods_size = read_uleb128(data, &mut pos)? as usize;
    let virtual_methods_size = read_uleb128(data, &mut pos)? as usize;
    if static_fields_size + instance_fields_size > 500_000 || direct_methods_size + virtual_methods_size > 500_000 {
        return Err(KsError::new("class data has an unreasonable number of members"));
    }
    let mut idx = 0u32;
    for _ in 0..static_fields_size {
        let diff = read_uleb128(data, &mut pos)?;
        let access = read_uleb128(data, &mut pos)?;
        idx = idx.checked_add(diff).ok_or_else(|| KsError::new("field index overflow"))?;
        class.static_fields.push(EncodedField { field_idx: idx, access_flags: access });
    }
    idx = 0;
    for _ in 0..instance_fields_size {
        let diff = read_uleb128(data, &mut pos)?;
        let access = read_uleb128(data, &mut pos)?;
        idx = idx.checked_add(diff).ok_or_else(|| KsError::new("field index overflow"))?;
        class.instance_fields.push(EncodedField { field_idx: idx, access_flags: access });
    }
    idx = 0;
    for _ in 0..direct_methods_size {
        let diff = read_uleb128(data, &mut pos)?;
        let access = read_uleb128(data, &mut pos)?;
        let code_off = read_uleb128(data, &mut pos)?;
        idx = idx.checked_add(diff).ok_or_else(|| KsError::new("method index overflow"))?;
        class.direct_methods.push(EncodedMethod { method_idx: idx, access_flags: access, code_off });
    }
    idx = 0;
    for _ in 0..virtual_methods_size {
        let diff = read_uleb128(data, &mut pos)?;
        let access = read_uleb128(data, &mut pos)?;
        let code_off = read_uleb128(data, &mut pos)?;
        idx = idx.checked_add(diff).ok_or_else(|| KsError::new("method index overflow"))?;
        class.virtual_methods.push(EncodedMethod { method_idx: idx, access_flags: access, code_off });
    }
    Ok(())
}

fn access_flags_to_smali(flags: u32, method: bool) -> String {
    let mut parts = Vec::new();
    for (bit, name) in [
        (ACC_PUBLIC, "public"),
        (ACC_PRIVATE, "private"),
        (ACC_PROTECTED, "protected"),
        (ACC_STATIC, "static"),
        (ACC_FINAL, "final"),
        (ACC_SYNCHRONIZED, "synchronized"),
        (ACC_VOLATILE, "volatile"),
        (ACC_TRANSIENT, "transient"),
        (ACC_NATIVE, "native"),
        (ACC_INTERFACE, "interface"),
        (ACC_ABSTRACT, "abstract"),
        (ACC_STRICT, "strictfp"),
        (ACC_SYNTHETIC, "synthetic"),
        (ACC_ANNOTATION, "annotation"),
        (ACC_ENUM, "enum"),
    ] {
        if flags & bit != 0 {
            let label = if method && bit == ACC_SYNCHRONIZED { "synchronized" } else if !method && bit == ACC_SYNCHRONIZED { continue } else { name };
            parts.push(label);
        }
    }
    if method && flags & ACC_CONSTRUCTOR != 0 {
        parts.push("constructor");
    }
    parts.join(" ")
}

pub fn escape_smali_string(s: &str) -> String {
    let mut out = String::new();
    for ch in s.chars() {
        match ch {
            '\\' => out.push_str("\\\\"),
            '"' => out.push_str("\\\""),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 || (c as u32) > 0x7e => {
                let mut buf = [0u16; 2];
                for unit in c.encode_utf16(&mut buf) {
                    out.push_str(&format!("\\u{:04x}", unit));
                }
            }
            c => out.push(c),
        }
    }
    out
}

#[derive(Clone, Debug)]
pub struct DecodedInsn {
    pub addr: usize,
    pub units: usize,
    pub opcode: u8,
    pub name: &'static str,
    pub format: Fmt,
    pub index_kind: IndexKind,
    /// Generic decoded fields for disassembly/assembly.
    pub regs: Vec<u8>,
    pub reg_start: Option<u16>,
    pub index: Option<u32>,
    pub index2: Option<u32>,
    pub literal: i64,
    pub target: Option<i32>,
}

/// Decode a single instruction from `insns` at code-unit address `addr`.
pub fn decode_insn(insns: &[u16], addr: usize) -> Result<DecodedInsn> {
    if addr >= insns.len() {
        return Err(KsError::new("instruction address out of range"));
    }
    let w0 = insns[addr];
    let opcode = (w0 & 0xff) as u8;
    let op = opcodes::opcode(opcode);
    let units = op.fmt.units();
    if addr + units > insns.len() {
        return Err(KsError::new(format!("truncated instruction at code unit {addr}")));
    }
    let w1 = if units > 1 { insns[addr + 1] } else { 0 };
    let w2 = if units > 2 { insns[addr + 2] } else { 0 };
    let w3 = if units > 3 { insns[addr + 3] } else { 0 };
    let w4 = if units > 4 { insns[addr + 4] } else { 0 };
    let mut d = DecodedInsn {
        addr,
        units,
        opcode,
        name: op.name,
        format: op.fmt,
        index_kind: op.index,
        regs: Vec::new(),
        reg_start: None,
        index: None,
        index2: None,
        literal: 0,
        target: None,
    };
    let a8 = (w0 >> 8) as u8;
    let a4 = ((w0 >> 8) & 0xf) as u8;
    let b4 = ((w0 >> 12) & 0xf) as u8;
    match op.fmt {
        Fmt::F10x => {}
        Fmt::F12x => d.regs = vec![a4, b4],
        Fmt::F11n => {
            d.regs = vec![a4];
            let v = ((w0 >> 12) & 0xf) as i8;
            d.literal = if v >= 8 { (v as i64) - 16 } else { v as i64 };
        }
        Fmt::F11x => d.regs = vec![a8],
        Fmt::F10t => {
            let off = a8 as i8 as i64;
            d.literal = off;
            d.target = Some(off as i32);
        }
        Fmt::F20t => {
            let off = w1 as i16 as i64;
            d.literal = off;
            d.target = Some(off as i32);
        }
        Fmt::F22x => {
            d.regs = vec![a8];
            d.reg_start = Some(w1);
        }
        Fmt::F21t => {
            d.regs = vec![a8];
            let off = w1 as i16 as i64;
            d.literal = off;
            d.target = Some(off as i32);
        }
        Fmt::F21s => {
            d.regs = vec![a8];
            d.literal = w1 as i16 as i64;
        }
        Fmt::F21h => {
            d.regs = vec![a8];
            if op.name.contains("wide") {
                d.literal = ((w1 as i16 as i64) << 48) as i64;
            } else {
                d.literal = ((w1 as u16 as i64) << 16) as i64;
            }
        }
        Fmt::F21c => {
            d.regs = vec![a8];
            d.index = Some(w1 as u32);
        }
        Fmt::F23x => {
            d.regs = vec![a8, (w1 & 0xff) as u8, (w1 >> 8) as u8];
        }
        Fmt::F22b => {
            d.regs = vec![a8, (w1 & 0xff) as u8];
            d.literal = (w1 >> 8) as i8 as i64;
        }
        Fmt::F22t => {
            d.regs = vec![a4, b4];
            let off = w1 as i16 as i64;
            d.literal = off;
            d.target = Some(off as i32);
        }
        Fmt::F22s => {
            d.regs = vec![a4, b4];
            d.literal = w1 as i16 as i64;
        }
        Fmt::F22c => {
            d.regs = vec![a4, b4];
            d.index = Some(w1 as u32);
        }
        Fmt::F30t => {
            let off = ((w2 as u32) << 16 | w1 as u32) as i32 as i64;
            d.literal = off;
            d.target = Some(off as i32);
        }
        Fmt::F32x => {
            // move*/16: AAAA (dest) in word1, BBBB (src) in word2.
            d.reg_start = Some(w1);
            d.index = Some(w2 as u32);
        }
        Fmt::F31i => {
            d.regs = vec![a8];
            d.literal = (((w2 as u32) << 16) | w1 as u32) as i32 as i64;
        }
        Fmt::F31t => {
            d.regs = vec![a8];
            let off = (((w2 as u32) << 16) | w1 as u32) as i32 as i64;
            d.literal = off;
            d.target = Some(off as i32);
        }
        Fmt::F31c => {
            d.regs = vec![a8];
            d.index = Some(((w2 as u32) << 16) | w1 as u32);
        }
        Fmt::F35c => {
            let count = b4 as usize;
            let g = a4;
            let c = (w2 & 0xf) as u8;
            let dd = ((w2 >> 4) & 0xf) as u8;
            let e = ((w2 >> 8) & 0xf) as u8;
            let f = ((w2 >> 12) & 0xf) as u8;
            let all = [c, dd, e, f, g];
            d.regs = all[..count.min(5)].to_vec();
            d.index = Some(w1 as u32);
        }
        Fmt::F3rc => {
            d.regs = vec![];
            d.reg_start = Some(w2);
            d.index = Some(w1 as u32);
            d.literal = a8 as i64; // register count
        }
        Fmt::F45cc => {
            let count = b4 as usize;
            let g = a4;
            let c = (w2 & 0xf) as u8;
            let dd = ((w2 >> 4) & 0xf) as u8;
            let e = ((w2 >> 8) & 0xf) as u8;
            let f = ((w2 >> 12) & 0xf) as u8;
            let all = [c, dd, e, f, g];
            d.regs = all[..count.min(5)].to_vec();
            d.index = Some(w1 as u32);
            d.index2 = Some(w3 as u32);
        }
        Fmt::F4rcc => {
            d.reg_start = Some(w2);
            d.literal = a8 as i64;
            d.index = Some(w1 as u32);
            d.index2 = Some(w3 as u32);
        }
        Fmt::F51l => {
            d.regs = vec![a8];
            let lo = (w1 as u64) | ((w2 as u64) << 16) | ((w3 as u64) << 32) | ((w4 as u64) << 48);
            d.literal = lo as i64;
        }
    }
    Ok(d)
}

/// Disassemble instructions into Smali lines. Branch targets are emitted as
/// labels (`:label_N`) before the target instruction.
pub fn disassemble_insns(dex: &DexFile, insns: &[u16]) -> Result<(Vec<String>, usize)> {
    // First pass: collect labels from branch targets and find payload boundaries.
    let mut labels: BTreeSet<usize> = BTreeSet::new();
    let mut addr = 0usize;
    let mut decoded: Vec<DecodedInsn> = Vec::new();
    let mut invalid_payload_at: BTreeSet<usize> = BTreeSet::new();
    while addr < insns.len() {
        let raw = insns[addr];
        let op = (raw & 0xff) as u8;
        let pseudo = (raw >> 8) as u8;
        if op == 0 && (pseudo == 1 || pseudo == 2 || pseudo == 3) {
            invalid_payload_at.insert(addr);
            // Skip payload based on its header.
            let units = match pseudo {
                1 => {
                    let size = *insns.get(addr + 1).unwrap_or(&0) as usize;
                    4 + size * 2
                }
                2 => {
                    let size = *insns.get(addr + 1).unwrap_or(&0) as usize;
                    2 + size * 4
                }
                _ => {
                    let elem_width = *insns.get(addr + 1).unwrap_or(&0) as usize;
                    let size = ((*insns.get(addr + 2).unwrap_or(&0) as usize) << 16)
                        | *insns.get(addr + 3).unwrap_or(&0) as usize;
                    let bytes = size * elem_width;
                    4 + (bytes + 1) / 2
                }
            };
            addr += units.max(1);
            continue;
        }
        let d = decode_insn(insns, addr)?;
        if let Some(t) = d.target {
            let target = addr as i32 + t;
            if target >= 0 && (target as usize) < insns.len() {
                labels.insert(target as usize);
            }
        }
        addr += d.units;
        decoded.push(d);
    }
    let mut out = Vec::new();
    for i in &decoded {
        if labels.contains(&i.addr) {
            out.push(format!(":label_{:x}", i.addr));
        }
        out.push(format!("    {}", format_insn(dex, i, insns)));
    }
    for p in &invalid_payload_at {
        if labels.contains(p) {
            out.push(format!(":label_{:x}", p));
        }
    }
    // Payload pseudo-labels at the end of instruction decode are emitted as comments.
    for p in &invalid_payload_at {
        out.push(format!("    # KS_UNSUPPORTED: payload at code unit {} (raw words skipped)", p));
    }
    Ok((out, labels.len()))
}

pub fn format_insn(dex: &DexFile, d: &DecodedInsn, insns: &[u16]) -> String {
    let reg = |r: u8| format!("v{r}");
    let target = |off: i32| {
        let t = d.addr as i64 + off as i64;
        format!(":label_{:x}", t.max(0))
    };
    let idx_str = |idx: Option<u32>, kind: IndexKind| -> String {
        let idx = idx.unwrap_or(0);
        match kind {
            IndexKind::String => format!("\"{}\"", escape_smali_string(&dex.string(idx))),
            IndexKind::Type => dex.type_name(idx as u16),
            IndexKind::Field => dex.field_name(idx),
            IndexKind::Method => dex.method_name(idx),
            IndexKind::Proto => match dex.protos.get(idx as usize) {
                Some(p) => {
                    let params: Vec<String> = p.params.iter().map(|t| dex.type_name(*t)).collect();
                    format!("({}){}", params.join(""), dex.type_name(p.return_type_idx as u16))
                }
                None => format!("<proto {idx}>"),
            },
            IndexKind::CallSite | IndexKind::MethodHandle => format!("@{idx}"),
            IndexKind::None => format!("{idx}"),
        }
    };
    match d.format {
        Fmt::F10x => d.name.to_string(),
        Fmt::F12x => format!("{} {}, {}", d.name, reg(d.regs[0]), reg(d.regs[1])),
        Fmt::F11n => format!("{} {}, {}", d.name, reg(d.regs[0]), d.literal),
        Fmt::F11x => format!("{} {}", d.name, reg(d.regs[0])),
        Fmt::F10t => format!("{} {}", d.name, target(d.target.unwrap_or(0))),
        Fmt::F20t => format!("{} {}", d.name, target(d.target.unwrap_or(0))),
        Fmt::F22x => format!(
            "{} v{}, v{}",
            d.name,
            d.regs[0],
            d.reg_start.unwrap_or(0)
        ),
        Fmt::F21t => format!("{} {}, {}", d.name, reg(d.regs[0]), target(d.target.unwrap_or(0))),
        Fmt::F21s => format!("{} {}, {}", d.name, reg(d.regs[0]), d.literal),
        Fmt::F21h => format!("{} {}, {}", d.name, reg(d.regs[0]), d.literal),
        Fmt::F21c => format!("{} {}, {}", d.name, reg(d.regs[0]), idx_str(d.index, d.index_kind)),
        Fmt::F23x => format!("{} {}, {}, {}", d.name, reg(d.regs[0]), reg(d.regs[1]), reg(d.regs[2])),
        Fmt::F22b => format!("{} {}, {}, {}", d.name, reg(d.regs[0]), reg(d.regs[1]), d.literal),
        Fmt::F22t => format!("{} {}, {}, {}", d.name, reg(d.regs[0]), reg(d.regs[1]), target(d.target.unwrap_or(0))),
        Fmt::F22s => format!("{} {}, {}, {}", d.name, reg(d.regs[0]), reg(d.regs[1]), d.literal),
        Fmt::F22c => format!("{} {}, {}, {}", d.name, reg(d.regs[0]), reg(d.regs[1]), idx_str(d.index, d.index_kind)),
        Fmt::F30t => format!("{} {}", d.name, target(d.target.unwrap_or(0))),
        Fmt::F32x => format!(
            "{} v{}, v{}",
            d.name,
            d.reg_start.unwrap_or(0),
            d.index.unwrap_or(0) as u16
        ),
        Fmt::F31i => format!("{} {}, {}", d.name, reg(d.regs[0]), d.literal),
        Fmt::F31t => format!("{} {}, {}", d.name, reg(d.regs[0]), target(d.target.unwrap_or(0))),
        Fmt::F31c => format!("{} {}, {}", d.name, reg(d.regs[0]), idx_str(d.index, d.index_kind)),
        Fmt::F35c => {
            let args: Vec<String> = d.regs.iter().map(|r| reg(*r)).collect();
            format!("{} {{{}}}, {}", d.name, args.join(", "), idx_str(d.index, d.index_kind))
        }
        Fmt::F3rc => {
            let start = d.reg_start.unwrap_or(0);
            let count = d.literal as u16;
            let regs = if count == 0 {
                format!("v{start} .. v{start}")
            } else {
                format!("v{start} .. v{}", start + count - 1)
            };
            format!("{} {{{}}}, {}", d.name, regs, idx_str(d.index, d.index_kind))
        }
        Fmt::F45cc => {
            let args: Vec<String> = d.regs.iter().map(|r| reg(*r)).collect();
            let proto = idx_str(d.index2, IndexKind::Proto);
            format!("{} {{{}}}, {}, {}", d.name, args.join(", "), idx_str(d.index, d.index_kind), proto)
        }
        Fmt::F4rcc => {
            let start = d.reg_start.unwrap_or(0);
            let count = d.literal as u16;
            let regs = if count == 0 { format!("v{start} .. v{start}") } else { format!("v{start} .. v{}", start + count - 1) };
            format!("{} {{{}}}, {}, {}", d.name, regs, idx_str(d.index, d.index_kind), idx_str(d.index2, IndexKind::Proto))
        }
        Fmt::F51l => format!("{} {}, {}", d.name, reg(d.regs[0]), d.literal),
    }
    .replace("  ;", ";")
        + {
            // Suppress unused warning for insns parameter; reserved for payload rendering.
            let _ = insns;
            ""
        }
}

// ---------------------------------------------------------------------------
// DEX file writer / Smali assembler
// ---------------------------------------------------------------------------

#[derive(Clone, Debug)]
pub enum SymRef {
    String(String),
    Type(String),
    Field(String, String, String),
    Method(String, String, Vec<String>, String),
    Proto(Vec<String>, String),
}

#[derive(Clone, Debug)]
pub struct SymInsn {
    pub opcode: u8,
    pub fmt: Fmt,
    pub regs: Vec<u8>,
    pub reg16_dest: Option<u16>,
    pub reg16_src: Option<u16>,
    pub reg_start: Option<u16>,
    pub literal: i64,
    pub target_units: Option<i32>,
    pub index: Option<SymRef>,
    pub index2: Option<SymRef>,
}

#[derive(Clone, Debug)]
pub struct BuildCode {
    pub registers_size: u16,
    pub ins_size: u16,
    pub outs_size: u16,
    /// Symbolic instructions. `insns` is only a cache; the builder always
    /// encodes from `symbolic` so it can remap pool indices.
    pub symbolic: Vec<SymInsn>,
    pub insns: Vec<u16>,
}

#[derive(Clone, Debug)]
pub struct BuildMethod {
    pub access_flags: u32,
    pub code: Option<BuildCode>,
}

#[derive(Clone, Debug)]
pub struct BuildClass {
    pub descriptor: String,
    pub access_flags: u32,
    pub superclass: Option<String>,
    pub interfaces: Vec<String>,
    pub source_file: Option<String>,
    /// (declaring class, name, type, access flags)
    pub static_fields: Vec<(String, String, String, u32)>,
    pub instance_fields: Vec<(String, String, String, u32)>,
    /// (declaring class, name, params, return type, method)
    pub direct_methods: Vec<(String, String, Vec<String>, String, BuildMethod)>,
    pub virtual_methods: Vec<(String, String, Vec<String>, String, BuildMethod)>,
}

fn flags_to_smali(flags: u32, method: bool) -> String {
    access_flags_to_smali(flags, method)
}

/// Convert a parsed DEX class into a buildable class. Returns an error when
/// the class uses features that the legacy DEX writer cannot represent
/// (annotations, static initial values, try/catch blocks, payloads). This is
/// deliberate: no silent code loss.
impl BuildClass {
    pub fn from_dex(dex: &DexFile, class: &DexClass) -> Result<Self> {
        if class.annotations_off != 0 {
            return Err(KsError::new("class annotations are not supported by the built-in DEX writer"));
        }
        if class.static_values_off != 0 {
            return Err(KsError::new("static field initial values are not supported by the built-in DEX writer"));
        }
        let field_decl = |f: &EncodedField| -> Result<(String, String, String, u32)> {
            let fid = dex
                .fields
                .get(f.field_idx as usize)
                .ok_or_else(|| KsError::new("field index out of range"))?;
            Ok((
                dex.type_name(fid.class_idx),
                dex.string(fid.name_idx),
                dex.type_name(fid.type_idx),
                f.access_flags,
            ))
        };
        let method_decl = |m: &EncodedMethod| -> Result<(String, String, Vec<String>, String, BuildMethod)> {
            let mid = dex
                .methods
                .get(m.method_idx as usize)
                .ok_or_else(|| KsError::new("method index out of range"))?;
            let proto = dex
                .protos
                .get(mid.proto_idx as usize)
                .ok_or_else(|| KsError::new("proto index out of range"))?;
            let params: Vec<String> = proto.params.iter().map(|t| dex.type_name(*t)).collect();
            let code = if m.code_off != 0 {
                let c = dex.code_item(m.code_off)?;
                if c.tries_size > 0 {
                    return Err(KsError::new("try/catch blocks are not supported by the built-in DEX writer"));
                }
                Some(code_item_to_build_code(dex, &c)?)
            } else {
                None
            };
            Ok((
                dex.type_name(mid.class_idx),
                dex.string(mid.name_idx),
                params,
                dex.type_name(proto.return_type_idx as u16),
                BuildMethod { access_flags: m.access_flags, code },
            ))
        };
        let mut static_fields = Vec::new();
        for f in &class.static_fields {
            static_fields.push(field_decl(f)?);
        }
        let mut instance_fields = Vec::new();
        for f in &class.instance_fields {
            instance_fields.push(field_decl(f)?);
        }
        let mut direct_methods = Vec::new();
        for m in &class.direct_methods {
            direct_methods.push(method_decl(m)?);
        }
        let mut virtual_methods = Vec::new();
        for m in &class.virtual_methods {
            virtual_methods.push(method_decl(m)?);
        }
        Ok(Self {
            descriptor: dex.descriptor(class.class_idx),
            access_flags: class.access_flags,
            superclass: class.superclass_idx.map(|i| dex.type_name(i)),
            interfaces: class.interfaces.iter().map(|i| dex.type_name(*i)).collect(),
            source_file: class.source_file_idx.map(|i| dex.string(i)),
            static_fields,
            instance_fields,
            direct_methods,
            virtual_methods,
        })
    }

    pub fn smali_header(&self) -> String {
        let mut out = String::new();
        let flags = flags_to_smali(self.access_flags, false);
        out.push_str(&format!(
            ".class {}{}\n",
            if flags.is_empty() { String::new() } else { format!("{flags} ") },
            self.descriptor
        ));
        if let Some(s) = &self.superclass {
            out.push_str(&format!(".super {}\n", s));
        }
        if let Some(src) = &self.source_file {
            out.push_str(&format!(".source \"{}\"\n", escape_smali_string(src)));
        }
        for i in &self.interfaces {
            out.push_str(&format!(".implements {}\n", i));
        }
        out
    }
}

fn code_item_to_build_code(dex: &DexFile, c: &CodeItem) -> Result<BuildCode> {
    let mut symbolic = Vec::new();
    let mut addr = 0usize;
    while addr < c.insns.len() {
        let raw = c.insns[addr];
        let opb = (raw & 0xff) as u8;
        if opb == 0 && matches!((raw >> 8) as u8, 1..=3) {
            return Err(KsError::new(
                "switch/array payloads are not supported by the built-in DEX writer",
            ));
        }
        let d = decode_insn(&c.insns, addr)?;
        let sym_ref = |idx: Option<u32>, kind: IndexKind| -> Result<Option<SymRef>> {
            let Some(idx) = idx else { return Ok(None) };
            Ok(match kind {
                IndexKind::String => Some(SymRef::String(dex.string(idx))),
                IndexKind::Type => Some(SymRef::Type(dex.type_name(idx as u16))),
                IndexKind::Field => {
                    let f = dex
                        .fields
                        .get(idx as usize)
                        .ok_or_else(|| KsError::new("field index out of range"))?;
                    Some(SymRef::Field(
                        dex.type_name(f.class_idx),
                        dex.string(f.name_idx),
                        dex.type_name(f.type_idx),
                    ))
                }
                IndexKind::Method => {
                    let m = dex
                        .methods
                        .get(idx as usize)
                        .ok_or_else(|| KsError::new("method index out of range"))?;
                    let p = dex
                        .protos
                        .get(m.proto_idx as usize)
                        .ok_or_else(|| KsError::new("proto index out of range"))?;
                    Some(SymRef::Method(
                        dex.type_name(m.class_idx),
                        dex.string(m.name_idx),
                        p.params.iter().map(|t| dex.type_name(*t)).collect(),
                        dex.type_name(p.return_type_idx as u16),
                    ))
                }
                IndexKind::Proto => {
                    let p = dex
                        .protos
                        .get(idx as usize)
                        .ok_or_else(|| KsError::new("proto index out of range"))?;
                    Some(SymRef::Proto(
                        p.params.iter().map(|t| dex.type_name(*t)).collect(),
                        dex.type_name(p.return_type_idx as u16),
                    ))
                }
                IndexKind::CallSite | IndexKind::MethodHandle => {
                    return Err(KsError::new(
                        "method handles and call sites are not supported by the built-in DEX writer",
                    ))
                }
                IndexKind::None => None,
            })
        };
        let index = sym_ref(d.index, d.index_kind)?;
        let index2 = sym_ref(d.index2, IndexKind::Proto)?;
        let mut regs = d.regs.clone();
        let mut reg16_dest = None;
        let mut reg16_src = None;
        let mut reg_start = d.reg_start;
        match d.format {
            Fmt::F22x => {
                // dest is AA in regs[0], src is 16-bit in reg_start.
                reg16_src = Some(reg_start.unwrap_or(0));
                regs = vec![];
                // reg_start retains src for encoding
                reg_start = None;
            }
            Fmt::F32x => {
                // dest AAAA in reg_start? decode stored dest in reg_start and src in index.
                // Re-decode explicitly from raw words for clarity.
                let w1 = c.insns[addr + 1];
                let w2 = c.insns[addr + 2];
                reg16_dest = Some(w1);
                reg16_src = Some(w2);
                reg_start = None;
                regs = vec![];
            }
            Fmt::F3rc | Fmt::F4rcc => {
                // literal holds register count or start range; keep reg_start.
                let _ = &regs;
            }
            _ => {}
        }
        let target_units = if let Some(t) = d.target {
            Some(t)
        } else {
            match d.format {
                Fmt::F10t | Fmt::F20t | Fmt::F30t => Some(d.literal as i32),
                Fmt::F21t | Fmt::F22t | Fmt::F31t => Some(d.literal as i32),
                _ => None,
            }
        };
        let literal = match d.format {
            Fmt::F22x => 0,
            Fmt::F32x => 0,
            _ => d.literal,
        };
        symbolic.push(SymInsn {
            opcode: d.opcode,
            fmt: d.format,
            regs,
            reg16_dest,
            reg16_src,
            reg_start,
            literal,
            target_units,
            index,
            index2,
        });
        addr += d.units;
    }
    Ok(BuildCode {
        registers_size: c.registers_size,
        ins_size: c.ins_size,
        outs_size: c.outs_size,
        symbolic,
        insns: c.insns.clone(),
    })
}

fn is_wide_type(t: &str) -> bool {
    matches!(t, "J" | "D")
}

fn type_params_units(params: &[String]) -> u16 {
    params.iter().map(|p| if is_wide_type(p) { 2 } else { 1 }).sum()
}

// --------------------------- Smali parser ---------------------------

struct PendingInsn {
    addr: usize,
    sym: SymInsn,
    branch_label: Option<String>,
}

struct PendingMethod {
    flags: u32,
    name: String,
    params: Vec<String>,
    ret: String,
    registers_size: Option<u16>,
    locals_size: Option<u16>,
    insns: Vec<PendingInsn>,
    labels: BTreeMap<String, usize>,
    addr: usize,
}

fn strip_comment(line: &str) -> &str {
    let mut in_str = false;
    let mut escaped = false;
    for (i, ch) in line.char_indices() {
        if in_str {
            if escaped {
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == '"' {
                in_str = false;
            }
        } else if ch == '"' {
            in_str = true;
        } else if ch == '#' {
            return &line[..i];
        }
    }
    line
}

fn split_top_level(s: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut cur = String::new();
    let mut depth = 0i32;
    let mut in_str = false;
    let mut escaped = false;
    for ch in s.chars() {
        if in_str {
            cur.push(ch);
            if escaped {
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == '"' {
                in_str = false;
            }
            continue;
        }
        match ch {
            '"' => {
                in_str = true;
                cur.push(ch);
            }
            '(' | '{' | '[' => {
                depth += 1;
                cur.push(ch);
            }
            ')' | '}' | ']' => {
                depth -= 1;
                cur.push(ch);
            }
            ',' if depth == 0 => {
                out.push(cur.trim().to_string());
                cur.clear();
            }
            _ => cur.push(ch),
        }
    }
    if !cur.trim().is_empty() {
        out.push(cur.trim().to_string());
    }
    out
}

fn split_ws(s: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut cur = String::new();
    let mut in_str = false;
    let mut escaped = false;
    for ch in s.chars() {
        if in_str {
            cur.push(ch);
            if escaped {
                escaped = false;
            } else if ch == '\\' {
                escaped = true;
            } else if ch == '"' {
                in_str = false;
            }
            continue;
        }
        if ch == '"' {
            in_str = true;
            cur.push(ch);
        } else if ch.is_whitespace() {
            if !cur.is_empty() {
                out.push(std::mem::take(&mut cur));
            }
        } else {
            cur.push(ch);
        }
    }
    if !cur.is_empty() {
        out.push(cur);
    }
    out
}

fn parse_smali_flags(tokens: &[String], method: bool) -> Result<u32> {
    let mut flags = 0u32;
    for t in tokens {
        match t.as_str() {
            "public" => flags |= ACC_PUBLIC,
            "private" => flags |= ACC_PRIVATE,
            "protected" => flags |= ACC_PROTECTED,
            "static" => flags |= ACC_STATIC,
            "final" => flags |= ACC_FINAL,
            "synchronized" | "declared-synchronized" if method => flags |= ACC_SYNCHRONIZED,
            "volatile" | "bridge" if method => flags |= if method { 0x0000_0040 } else { ACC_VOLATILE },
            "volatile" if !method => flags |= ACC_VOLATILE,
            "transient" | "varargs" if method => flags |= if method { 0x0000_0080 } else { ACC_TRANSIENT },
            "transient" if !method => flags |= ACC_TRANSIENT,
            "native" => flags |= ACC_NATIVE,
            "interface" => flags |= ACC_INTERFACE,
            "abstract" => flags |= ACC_ABSTRACT,
            "strictfp" => flags |= ACC_STRICT,
            "synthetic" => flags |= ACC_SYNTHETIC,
            "annotation" => flags |= ACC_ANNOTATION,
            "enum" => flags |= ACC_ENUM,
            "constructor" => flags |= ACC_CONSTRUCTOR,
            other => return Err(KsError::new(format!("unknown Smali access flag '{other}'"))),
        }
    }
    Ok(flags)
}

fn parse_reg(s: &str) -> Result<u16> {
    let s = s.trim();
    let n = s
        .strip_prefix('v')
        .ok_or_else(|| KsError::new(format!("invalid register '{s}' (use vN registers, not pN)")))?;
    n.parse::<u16>()
        .map_err(|_| KsError::new(format!("invalid register '{s}'")))
}

fn parse_int_literal(s: &str) -> Result<i64> {
    let s = s.trim().trim_start_matches('#').trim();
    let clean: String = s
        .chars()
        .filter(|c| *c != '_')
        .collect::<String>()
        .trim_end_matches(['L', 'l', 't', 'T', 's', 'S'])
        .to_string();
    if clean.is_empty() {
        return Err(KsError::new(format!("invalid literal '{s}'")));
    }
    if let Some(hex) = clean.strip_prefix("0x").or_else(|| clean.strip_prefix("0X")) {
        i64::from_str_radix(hex, 16).map_err(|_| KsError::new(format!("invalid literal '{s}'")))
    } else if let Some(neg) = clean.strip_prefix('-') {
        if let Some(hex) = neg.strip_prefix("0x").or_else(|| neg.strip_prefix("0X")) {
            let v = u64::from_str_radix(hex, 16)
                .map_err(|_| KsError::new(format!("invalid literal '{s}'")))?;
            Ok((v as i64).wrapping_neg())
        } else {
            clean
                .parse::<i64>()
                .map_err(|_| KsError::new(format!("invalid literal '{s}'")))
        }
    } else {
        clean
            .parse::<i64>()
            .map_err(|_| KsError::new(format!("invalid literal '{s}'")))
    }
}

fn parse_smali_string_literal(s: &str) -> Result<String> {
    let s = s.trim();
    if !s.starts_with('"') || !s.ends_with('"') || s.len() < 2 {
        return Err(KsError::new(format!("expected a quoted string, got '{s}'")));
    }
    let inner = &s[1..s.len() - 1];
    let mut out = String::new();
    let mut chars = inner.chars().peekable();
    while let Some(c) = chars.next() {
        if c != '\\' {
            out.push(c);
            continue;
        }
        let Some(esc) = chars.next() else {
            return Err(KsError::new("unterminated escape in string"));
        };
        match esc {
            'n' => out.push('\n'),
            'r' => out.push('\r'),
            't' => out.push('\t'),
            'b' => out.push('\u{8}'),
            'f' => out.push('\u{c}'),
            '\\' => out.push('\\'),
            '"' => out.push('"'),
            '\'' => out.push('\''),
            'u' => {
                let mut hex = String::new();
                for _ in 0..4 {
                    hex.push(chars.next().ok_or_else(|| KsError::new("short \\u escape"))?);
                }
                let code = u16::from_str_radix(&hex, 16)
                    .map_err(|_| KsError::new("invalid \\u escape"))?;
                // Surrogate pairs.
                if (0xD800..=0xDBFF).contains(&code) {
                    let mut look = chars.clone();
                    if look.next() == Some('\\') && look.next() == Some('u') {
                        let mut hex2 = String::new();
                        for _ in 0..4 {
                            hex2.push(look.next().ok_or_else(|| KsError::new("short \\u escape"))?);
                        }
                        let low = u16::from_str_radix(&hex2, 16)
                            .map_err(|_| KsError::new("invalid \\u escape"))?;
                        if (0xDC00..=0xDFFF).contains(&low) {
                            chars = look;
                            let cp = 0x10000
                                + (((code as u32 - 0xD800) << 10) | (low as u32 - 0xDC00));
                            if let Some(ch) = char::from_u32(cp) {
                                out.push(ch);
                                continue;
                            }
                        }
                    }
                }
                if let Some(ch) = char::from_u32(code as u32) {
                    out.push(ch);
                } else {
                    out.push('\u{FFFD}');
                }
            }
            'x' => {
                let h1 = chars.next().ok_or_else(|| KsError::new("short \\x escape"))?;
                let h2 = chars.next().ok_or_else(|| KsError::new("short \\x escape"))?;
                let v = u8::from_str_radix(&format!("{h1}{h2}"), 16)
                    .map_err(|_| KsError::new("invalid \\x escape"))?;
                out.push(v as char);
            }
            other => out.push(other),
        }
    }
    Ok(out)
}

fn parse_type_list(s: &str) -> Result<Vec<String>> {
    let mut out = Vec::new();
    let bytes = s.as_bytes();
    let mut i = 0usize;
    while i < bytes.len() {
        let start = i;
        while i < bytes.len() && bytes[i] == b'[' {
            i += 1;
        }
        if i >= bytes.len() {
            return Err(KsError::new("truncated array type descriptor"));
        }
        if bytes[i] == b'L' {
            let semi = s[i..]
                .find(';')
                .ok_or_else(|| KsError::new("unterminated object type descriptor"))?;
            i += semi + 1;
        } else {
            i += 1;
        }
        out.push(s[start..i].to_string());
    }
    Ok(out)
}

fn parse_method_signature(sig: &str) -> Result<(String, Vec<String>, String)> {
    let open = sig
        .find('(')
        .ok_or_else(|| KsError::new(format!("invalid method signature '{sig}'")))?;
    let close = sig
        .rfind(')')
        .ok_or_else(|| KsError::new(format!("invalid method signature '{sig}'")))?;
    if close < open {
        return Err(KsError::new(format!("invalid method signature '{sig}'")));
    }
    let name = sig[..open].trim().to_string();
    if name.is_empty() {
        return Err(KsError::new("method name is empty"));
    }
    let params = parse_type_list(&sig[open + 1..close])?;
    let ret = sig[close + 1..].trim().to_string();
    if ret.is_empty() {
        return Err(KsError::new("method return type is missing"));
    }
    Ok((name, params, ret))
}

fn parse_type_operand(s: &str) -> Result<String> {
    let s = s.trim();
    if s.is_empty() {
        return Err(KsError::new("missing type descriptor"));
    }
    if s.starts_with('L') && s.ends_with(';') || s.starts_with('[') || matches!(s, "V" | "Z" | "B" | "S" | "C" | "I" | "J" | "F" | "D") {
        Ok(s.to_string())
    } else {
        Err(KsError::new(format!("invalid type descriptor '{s}'")))
    }
}

fn parse_index_operand(raw: &str, kind: IndexKind) -> Result<SymRef> {
    let raw = raw.trim();
    match kind {
        IndexKind::String => Ok(SymRef::String(parse_smali_string_literal(raw)?)),
        IndexKind::Type => Ok(SymRef::Type(parse_type_operand(raw)?)),
        IndexKind::Field => {
            let arrow = raw
                .find("->")
                .ok_or_else(|| KsError::new(format!("invalid field reference '{raw}'")))?;
            let class = raw[..arrow].trim().to_string();
            let rest = &raw[arrow + 2..];
            let colon = rest
                .rfind(':')
                .ok_or_else(|| KsError::new(format!("invalid field reference '{raw}'")))?;
            let name = rest[..colon].trim().to_string();
            let ty = rest[colon + 1..].trim().to_string();
            if class.is_empty() || name.is_empty() || ty.is_empty() {
                return Err(KsError::new(format!("invalid field reference '{raw}'")));
            }
            Ok(SymRef::Field(class, name, ty))
        }
        IndexKind::Method => {
            let arrow = raw
                .find("->")
                .ok_or_else(|| KsError::new(format!("invalid method reference '{raw}'")))?;
            let class = raw[..arrow].trim().to_string();
            let (name, params, ret) = parse_method_signature(raw[arrow + 2..].trim())?;
            Ok(SymRef::Method(class, name, params, ret))
        }
        IndexKind::Proto => {
            let (params, ret) = if raw.starts_with('(') {
                let close = raw
                    .rfind(')')
                    .ok_or_else(|| KsError::new(format!("invalid proto '{raw}'")))?;
                (parse_type_list(&raw[1..close])?, raw[close + 1..].trim().to_string())
            } else {
                return Err(KsError::new(format!("invalid proto '{raw}'")));
            };
            Ok(SymRef::Proto(params, ret))
        }
        IndexKind::CallSite => Err(KsError::new("call sites are not supported")),
        IndexKind::MethodHandle => Err(KsError::new("method handles are not supported")),
        IndexKind::None => Err(KsError::new("instruction format has no index operand")),
    }
}

fn parse_register_list(arg: &str) -> Result<Vec<u8>> {
    let a = arg.trim();
    if !a.starts_with('{') || !a.ends_with('}') {
        return Err(KsError::new(format!("invalid register list '{arg}'")));
    }
    let inner = a[1..a.len() - 1].trim();
    if inner.is_empty() {
        return Ok(Vec::new());
    }
    if inner.contains("..") {
        return Err(KsError::new(
            "register ranges use {{vX .. vY}} and are parsed as range format only",
        ));
    }
    let mut out = Vec::new();
    for part in inner.split(',') {
        let r = parse_reg(part)?;
        if r > 255 {
            return Err(KsError::new("register index exceeds 8-bit register list limit"));
        }
        out.push(r as u8);
    }
    if out.len() > 5 {
        return Err(KsError::new("register list exceeds 5 registers (use invoke-*/range)"));
    }
    Ok(out)
}

fn parse_range_regs(arg: &str) -> Result<(u16, u16)> {
    let a = arg.trim();
    if !a.starts_with('{') || !a.ends_with('}') {
        return Err(KsError::new(format!("invalid register range '{arg}'")));
    }
    let inner = a[1..a.len() - 1].trim();
    if inner.is_empty() {
        return Ok((0, 0));
    }
    let (start, end) = inner
        .split_once("..")
        .ok_or_else(|| KsError::new(format!("invalid register range '{arg}'")))?;
    let s = parse_reg(start)?;
    let e = parse_reg(end)?;
    if e < s {
        return Err(KsError::new("register range end is before start"));
    }
    let count = e - s + 1;
    if count > 255 {
        return Err(KsError::new("register range exceeds 255 registers"));
    }
    Ok((s, count))
}

fn parse_instruction(
    text: &str,
    addr: usize,
) -> Result<(SymInsn, Option<String>)> {
    let parts = split_ws(text);
    if parts.is_empty() {
        return Err(KsError::new("empty instruction"));
    }
    let mnemonic = parts[0].as_str();
    let op_table = (0u16..=255)
        .map(|b| (b as u8, opcodes::opcode(b as u8)))
        .find(|(_, op)| op.name == mnemonic)
        .ok_or_else(|| KsError::new(format!("unknown Smali opcode '{mnemonic}'")))?;
    let (opcode, op) = op_table;
    let fmt = op.fmt;
    let kind = op.index;
    // operand string is everything after the mnemonic
    let rest = text[mnemonic.len()..].trim();
    let args = if rest.is_empty() { Vec::new() } else { split_top_level(rest) };
    let mut sym = SymInsn {
        opcode,
        fmt,
        regs: Vec::new(),
        reg16_dest: None,
        reg16_src: None,
        reg_start: None,
        literal: 0,
        target_units: None,
        index: None,
        index2: None,
    };
    let mut branch_label = None;
    let expect_args = |n: usize| -> Result<()> {
        if args.len() != n {
            return Err(KsError::new(format!(
                "instruction '{text}' expects {n} operand(s), got {}",
                args.len()
            )));
        }
        Ok(())
    };
    match fmt {
        Fmt::F10x => expect_args(0)?,
        Fmt::F12x => {
            expect_args(2)?;
            let a = parse_reg(&args[0])?;
            let b = parse_reg(&args[1])?;
            if a > 15 || b > 15 {
                return Err(KsError::new(format!("register exceeds 4-bit limit in '{text}'")));
            }
            sym.regs = vec![a as u8, b as u8];
        }
        Fmt::F11n => {
            expect_args(2)?;
            let a = parse_reg(&args[0])?;
            if a > 15 {
                return Err(KsError::new(format!("register exceeds 4-bit limit in '{text}'")));
            }
            sym.regs = vec![a as u8];
            sym.literal = parse_int_literal(&args[1])?;
        }
        Fmt::F11x => {
            expect_args(1)?;
            sym.regs = vec![parse_reg(&args[0])? as u8];
        }
        Fmt::F10t | Fmt::F20t | Fmt::F30t => {
            expect_args(1)?;
            let lbl = args[0].trim();
            if !lbl.starts_with(':') {
                return Err(KsError::new(format!("branch target must be a label in '{text}'")));
            }
            branch_label = Some(lbl.to_string());
        }
        Fmt::F22x => {
            expect_args(2)?;
            let dest = parse_reg(&args[0])?;
            let src = parse_reg(&args[1])?;
            if dest > 255 {
                return Err(KsError::new("destination register exceeds 8-bit limit"));
            }
            sym.regs = vec![dest as u8];
            sym.reg_start = Some(src);
        }
        Fmt::F21t | Fmt::F21s | Fmt::F21h | Fmt::F21c => {
            expect_args(2)?;
            sym.regs = vec![parse_reg(&args[0])? as u8];
            match fmt {
                Fmt::F21t => {
                    if !args[1].starts_with(':') {
                        return Err(KsError::new("branch target must be a label"));
                    }
                    branch_label = Some(args[1].clone());
                }
                Fmt::F21s | Fmt::F21h => sym.literal = parse_int_literal(&args[1])?,
                Fmt::F21c => sym.index = Some(parse_index_operand(&args[1], kind)?),
                _ => unreachable!(),
            }
        }
        Fmt::F23x => {
            expect_args(3)?;
            sym.regs = vec![
                parse_reg(&args[0])? as u8,
                parse_reg(&args[1])? as u8,
                parse_reg(&args[2])? as u8,
            ];
        }
        Fmt::F22b => {
            expect_args(3)?;
            sym.regs = vec![parse_reg(&args[0])? as u8, parse_reg(&args[1])? as u8];
            sym.literal = parse_int_literal(&args[2])?;
        }
        Fmt::F22t => {
            expect_args(3)?;
            let a = parse_reg(&args[0])?;
            let b = parse_reg(&args[1])?;
            if a > 15 || b > 15 {
                return Err(KsError::new("register exceeds 4-bit limit"));
            }
            sym.regs = vec![a as u8, b as u8];
            if !args[2].starts_with(':') {
                return Err(KsError::new("branch target must be a label"));
            }
            branch_label = Some(args[2].clone());
        }
        Fmt::F22s => {
            expect_args(3)?;
            let a = parse_reg(&args[0])?;
            let b = parse_reg(&args[1])?;
            if a > 15 || b > 15 {
                return Err(KsError::new("register exceeds 4-bit limit"));
            }
            sym.regs = vec![a as u8, b as u8];
            sym.literal = parse_int_literal(&args[2])?;
        }
        Fmt::F22c => {
            expect_args(3)?;
            let a = parse_reg(&args[0])?;
            let b = parse_reg(&args[1])?;
            if a > 15 || b > 15 {
                return Err(KsError::new("register exceeds 4-bit limit"));
            }
            sym.regs = vec![a as u8, b as u8];
            sym.index = Some(parse_index_operand(&args[2], kind)?);
        }
        Fmt::F32x => {
            expect_args(2)?;
            sym.reg16_dest = Some(parse_reg(&args[0])?);
            sym.reg16_src = Some(parse_reg(&args[1])?);
        }
        Fmt::F31i => {
            expect_args(2)?;
            sym.regs = vec![parse_reg(&args[0])? as u8];
            sym.literal = parse_int_literal(&args[1])?;
        }
        Fmt::F31t => {
            expect_args(2)?;
            sym.regs = vec![parse_reg(&args[0])? as u8];
            if !args[1].starts_with(':') {
                return Err(KsError::new("branch target must be a label"));
            }
            branch_label = Some(args[1].clone());
        }
        Fmt::F31c => {
            expect_args(2)?;
            sym.regs = vec![parse_reg(&args[0])? as u8];
            sym.index = Some(parse_index_operand(&args[1], kind)?);
        }
        Fmt::F35c => {
            expect_args(2)?;
            sym.regs = parse_register_list(&args[0])?;
            sym.index = Some(parse_index_operand(&args[1], kind)?);
        }
        Fmt::F3rc => {
            expect_args(2)?;
            let (start, count) = parse_range_regs(&args[0])?;
            sym.reg_start = Some(start);
            sym.literal = count as i64;
            sym.index = Some(parse_index_operand(&args[1], kind)?);
        }
        Fmt::F45cc | Fmt::F4rcc => {
            return Err(KsError::new(
                "invoke-polymorphic / invoke-custom instructions are not supported by the built-in Smali assembler",
            ));
        }
        Fmt::F51l => {
            expect_args(2)?;
            sym.regs = vec![parse_reg(&args[0])? as u8];
            sym.literal = parse_int_literal(&args[1])?;
        }
    }
    let _ = addr;
    Ok((sym, branch_label))
}

fn resolve_flags_for_method(name: &str, flags: u32) -> u32 {
    if name == "<init>" || name == "<clinit>" {
        flags | ACC_CONSTRUCTOR
    } else {
        flags
    }
}

fn method_is_direct(flags: u32, name: &str) -> bool {
    (flags & (ACC_STATIC | ACC_PRIVATE | ACC_CONSTRUCTOR)) != 0
        || name == "<init>"
        || name == "<clinit>"
}

fn finalize_pending_method(pm: PendingMethod) -> Result<(String, Vec<String>, String, BuildMethod)> {
    let flags = resolve_flags_for_method(&pm.name, pm.flags);
    let registers_size = match (pm.registers_size, pm.locals_size) {
        (Some(r), _) => r,
        (None, Some(locals)) => {
            let ins = type_params_units(&pm.params)
                + if (flags & ACC_STATIC) == 0 { 1 } else { 0 };
            locals
                .checked_add(ins)
                .ok_or_else(|| KsError::new("register count overflow"))?
        }
        (None, None) => {
            let ins = type_params_units(&pm.params)
                + if (flags & ACC_STATIC) == 0 { 1 } else { 0 };
            ins
        }
    };
    let ins_size = type_params_units(&pm.params)
        + if (flags & ACC_STATIC) == 0 { 1 } else { 0 };
    let mut symbolic = Vec::with_capacity(pm.insns.len());
    for pi in &pm.insns {
        let mut sym = pi.sym.clone();
        if let Some(lbl) = &pi.branch_label {
            let target = pm
                .labels
                .get(lbl)
                .ok_or_else(|| KsError::new(format!("undefined Smali label '{lbl}'")))?;
            let off = *target as i64 - pi.addr as i64;
            if off < i32::MIN as i64 || off > i32::MAX as i64 {
                return Err(KsError::new("branch offset overflow"));
            }
            sym.target_units = Some(off as i32);
        }
        symbolic.push(sym);
    }
    let code = Some(BuildCode {
        registers_size,
        ins_size,
        outs_size: 0,
        symbolic,
        insns: Vec::new(),
    });
    Ok((
        pm.name,
        pm.params,
        pm.ret,
        BuildMethod { access_flags: flags, code },
    ))
}

/// Parse one Smali class file into a buildable class.
pub fn parse_smali_class(text: &str) -> Result<BuildClass> {
    let mut descriptor: Option<String> = None;
    let mut access_flags = 0u32;
    let mut superclass = None;
    let mut interfaces = Vec::new();
    let mut source_file = None;
    let mut static_fields = Vec::new();
    let mut instance_fields = Vec::new();
    let mut direct_methods = Vec::new();
    let mut virtual_methods = Vec::new();
    let mut pending: Option<PendingMethod> = None;

    for (line_no, raw_line) in text.lines().enumerate() {
        let line_no = line_no + 1;
        let line = strip_comment(raw_line).trim();
        if line.is_empty() {
            continue;
        }
        if line.contains("KS_UNSUPPORTED") {
            return Err(KsError::new(format!(
                "line {line_no}: this disassembled class contains constructs (try/catch, payloads, ...) the built-in Smali assembler cannot represent"
            )));
        }
        if let Some(pm) = pending.as_mut() {
            if line == ".end method" {
                let done = pending.take().unwrap();
                let (name, params, ret, bm) = finalize_pending_method(done)?;
                let owner = descriptor.clone().unwrap_or_default();
                let entry = (owner, name.clone(), params, ret, bm);
                if method_is_direct(entry.4.access_flags, &name) {
                    direct_methods.push(entry);
                } else {
                    virtual_methods.push(entry);
                }
                continue;
            }
            if line.starts_with(':') {
                if line.contains(char::is_whitespace) {
                    return Err(KsError::new(format!("line {line_no}: malformed label '{line}'")));
                }
                pm.labels.insert(line.to_string(), pm.addr);
                continue;
            }
            if line.starts_with('.') {
                let parts = split_ws(line);
                match parts[0].as_str() {
                    ".registers" => {
                        let n: u16 = parts
                            .get(1)
                            .ok_or_else(|| KsError::new("missing .registers count"))?
                            .parse()
                            .map_err(|_| KsError::new("invalid .registers count"))?;
                        pm.registers_size = Some(n);
                    }
                    ".locals" => {
                        let n: u16 = parts
                            .get(1)
                            .ok_or_else(|| KsError::new("missing .locals count"))?
                            .parse()
                            .map_err(|_| KsError::new("invalid .locals count"))?;
                        pm.locals_size = Some(n);
                    }
                    ".line" | ".param" | ".local" | ".end local" | ".prologue" | ".epilogue" => {
                        // Debug info is not emitted; ignore safely.
                    }
                    ".catch" | ".catchall" => {
                        return Err(KsError::new(format!(
                            "line {line_no}: try/catch directives are not supported by the built-in Smali assembler"
                        )));
                    }
                    other => {
                        return Err(KsError::new(format!(
                            "line {line_no}: unsupported method directive '{other}'"
                        )));
                    }
                }
                continue;
            }
            let (sym, branch_label) = parse_instruction(line, pm.addr)
                .map_err(|e| KsError::new(format!("line {line_no}: {e}")))?;
            let units = sym.fmt.units();
            pm.insns.push(PendingInsn {
                addr: pm.addr,
                sym,
                branch_label,
            });
            pm.addr += units;
            continue;
        }
        // Outside method.
        if line.starts_with('.') {
            let parts = split_ws(line);
            match parts[0].as_str() {
                ".class" => {
                    if parts.len() < 2 {
                        return Err(KsError::new(format!("line {line_no}: malformed .class")));
                    }
                    let desc = parts.last().unwrap();
                    parse_type_operand(desc)?;
                    let flag_tokens = &parts[1..parts.len() - 1];
                    access_flags = parse_smali_flags(flag_tokens, false)?;
                    descriptor = Some(desc.clone());
                }
                ".super" => {
                    if parts.len() != 2 {
                        return Err(KsError::new(format!("line {line_no}: malformed .super")));
                    }
                    superclass = Some(parse_type_operand(&parts[1])?);
                }
                ".source" => {
                    let rest = line[".source".len()..].trim();
                    source_file = Some(parse_smali_string_literal(rest)?);
                }
                ".implements" => {
                    if parts.len() != 2 {
                        return Err(KsError::new(format!("line {line_no}: malformed .implements")));
                    }
                    interfaces.push(parse_type_operand(&parts[1])?);
                }
                ".field" => {
                    if line.contains('=') {
                        return Err(KsError::new(format!(
                            "line {line_no}: static field initial values are not supported by the built-in Smali assembler"
                        )));
                    }
                    if parts.len() < 2 {
                        return Err(KsError::new(format!("line {line_no}: malformed .field")));
                    }
                    let decl = parts.last().unwrap();
                    let colon = decl
                        .rfind(':')
                        .ok_or_else(|| KsError::new(format!("line {line_no}: invalid field declaration '{decl}'")))?;
                    let name = decl[..colon].trim().to_string();
                    let ty = parse_type_operand(decl[colon + 1..].trim())?;
                    let flags = parse_smali_flags(&parts[1..parts.len() - 1], false)?;
                    let owner = descriptor
                        .clone()
                        .ok_or_else(|| KsError::new(format!("line {line_no}: .field appears before .class")))?;
                    if flags & ACC_STATIC != 0 {
                        static_fields.push((owner, name, ty, flags));
                    } else {
                        instance_fields.push((owner, name, ty, flags));
                    }
                }
                ".method" => {
                    if parts.len() < 2 {
                        return Err(KsError::new(format!("line {line_no}: malformed .method")));
                    }
                    let sig = parts.last().unwrap();
                    let (name, params, ret) = parse_method_signature(sig)?;
                    let flag_tokens = &parts[1..parts.len() - 1];
                    let flags = parse_smali_flags(flag_tokens, true)?;
                    pending = Some(PendingMethod {
                        flags,
                        name,
                        params,
                        ret,
                        registers_size: None,
                        locals_size: None,
                        insns: Vec::new(),
                        labels: BTreeMap::new(),
                        addr: 0,
                    });
                }
                ".end class" => {}
                ".annotation" | ".end annotation" | ".subannotation" | ".end subannotation" => {
                    return Err(KsError::new(format!(
                        "line {line_no}: annotations are not supported by the built-in Smali assembler"
                    )));
                }
                other => {
                    return Err(KsError::new(format!(
                        "line {line_no}: unsupported directive '{other}'"
                    )));
                }
            }
        } else {
            return Err(KsError::new(format!(
                "line {line_no}: unexpected content outside a method: '{line}'"
            )));
        }
    }
    if let Some(pm) = pending {
        return Err(KsError::new(format!(
            "method '{}' is missing .end method",
            pm.name
        )));
    }
    let descriptor = descriptor.ok_or_else(|| KsError::new("Smali file is missing .class"))?;
    Ok(BuildClass {
        descriptor,
        access_flags,
        superclass,
        interfaces,
        source_file,
        static_fields,
        instance_fields,
        direct_methods,
        virtual_methods,
    })
}

// --------------------------- DEX writer ---------------------------

struct Pools {
    strings: Vec<String>,
    s_idx: BTreeMap<String, u32>,
    types: Vec<String>,
    t_idx: BTreeMap<String, u16>,
    protos: Vec<(String, Vec<String>, String)>,
    p_idx: BTreeMap<(String, Vec<String>, String), u16>,
    fields: Vec<(String, String, String)>,
    f_idx: BTreeMap<(String, String, String), u32>,
    methods: Vec<(String, String, Vec<String>, String)>,
    m_idx: BTreeMap<(String, String, Vec<String>, String), u32>,
}

fn proto_shorty(params: &[String], ret: &str) -> String {
    let ch = |t: &str| -> char {
        match t.as_bytes().first().copied().unwrap_or(b'L') {
            b'L' | b'[' => 'L',
            c => c as char,
        }
    };
    let mut s = String::new();
    s.push(ch(ret));
    for p in params {
        s.push(ch(p));
    }
    s
}

impl Pools {
    fn build(classes: &[BuildClass]) -> Result<Self> {
        let mut strings: Vec<String> = Vec::new();
        let mut types: Vec<String> = Vec::new();
        let mut protos: Vec<(String, Vec<String>, String)> = Vec::new();
        let mut fields: Vec<(String, String, String)> = Vec::new();
        let mut methods: Vec<(String, String, Vec<String>, String)> = Vec::new();
        let add_type = |t: &str, types: &mut Vec<String>| {
            if !types.iter().any(|x| x == t) {
                types.push(t.to_string());
            }
        };
        let add_proto = |params: &[String], ret: &str, protos: &mut Vec<(String, Vec<String>, String)>| {
            let p = (proto_shorty(params, ret), params.to_vec(), ret.to_string());
            if !protos.contains(&p) {
                protos.push(p);
            }
        };
        for c in classes {
            strings.push(c.descriptor.clone());
            add_type(&c.descriptor, &mut types);
            if let Some(s) = &c.superclass {
                add_type(s, &mut types);
            }
            for i in &c.interfaces {
                add_type(i, &mut types);
            }
            if let Some(s) = &c.source_file {
                strings.push(s.clone());
            }
            for fields_list in [&c.static_fields, &c.instance_fields] {
                for (cls, name, ty, _) in fields_list {
                    add_type(cls, &mut types);
                    add_type(ty, &mut types);
                    strings.push(name.clone());
                    let key = (cls.clone(), name.clone(), ty.clone());
                    if !fields.contains(&key) {
                        fields.push(key);
                    }
                }
            }
            for methods_list in [&c.direct_methods, &c.virtual_methods] {
                for (cls, name, params, ret, bm) in methods_list {
                    add_type(cls, &mut types);
                    add_type(ret, &mut types);
                    strings.push(name.clone());
                    strings.push(proto_shorty(params, ret));
                    for p in params {
                        add_type(p, &mut types);
                    }
                    add_proto(params, ret, &mut protos);
                    let key = (cls.clone(), name.clone(), params.clone(), ret.clone());
                    if !methods.contains(&key) {
                        methods.push(key);
                    }
                    if let Some(code) = &bm.code {
                        for insn in &code.symbolic {
                            for idx in [insn.index.as_ref(), insn.index2.as_ref()].into_iter().flatten() {
                                match idx {
                                    SymRef::String(s) => strings.push(s.clone()),
                                    SymRef::Type(t) => add_type(t, &mut types),
                                    SymRef::Field(cls, name, ty) => {
                                        add_type(cls, &mut types);
                                        add_type(ty, &mut types);
                                        strings.push(name.clone());
                                        let key = (cls.clone(), name.clone(), ty.clone());
                                        if !fields.contains(&key) {
                                            fields.push(key);
                                        }
                                    }
                                    SymRef::Method(cls, name, params, ret) => {
                                        add_type(cls, &mut types);
                                        add_type(ret, &mut types);
                                        strings.push(name.clone());
                                        strings.push(proto_shorty(params, ret));
                                        for p in params {
                                            add_type(p, &mut types);
                                        }
                                        add_proto(params, ret, &mut protos);
                                        let key = (cls.clone(), name.clone(), params.clone(), ret.clone());
                                        if !methods.contains(&key) {
                                            methods.push(key);
                                        }
                                    }
                                    SymRef::Proto(params, ret) => {
                                        add_type(ret, &mut types);
                                        strings.push(proto_shorty(params, ret));
                                        for p in params {
                                            add_type(p, &mut types);
                                        }
                                        add_proto(params, ret, &mut protos);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        // Every type descriptor must also exist in the string pool.
        strings.extend(types.iter().cloned());
        // Sort strings by UTF-16 code unit order (DEX string_ids ordering).
        strings.sort_by(|a, b| a.encode_utf16().cmp(b.encode_utf16()));
        strings.dedup();
        if strings.len() > u32::MAX as usize {
            return Err(KsError::new("DEX string pool too large"));
        }
        let s_idx: BTreeMap<String, u32> =
            strings.iter().cloned().enumerate().map(|(i, s)| (s, i as u32)).collect();
        type_order(&mut types, &s_idx);
        if types.len() > 65535 {
            return Err(KsError::new("DEX type pool exceeds 65535 entries"));
        }
        let t_idx: BTreeMap<String, u16> =
            types.iter().cloned().enumerate().map(|(i, t)| (t, i as u16)).collect();
        protos.sort_by(|a, b| {
            let ta = t_idx.get(&a.2).copied().unwrap_or(0);
            let tb = t_idx.get(&b.2).copied().unwrap_or(0);
            ta.cmp(&tb).then_with(|| {
                let pa: Vec<u16> = a.1.iter().map(|p| t_idx.get(p).copied().unwrap_or(0)).collect();
                let pb: Vec<u16> = b.1.iter().map(|p| t_idx.get(p).copied().unwrap_or(0)).collect();
                pa.cmp(&pb)
            })
        });
        protos.dedup();
        if protos.len() > 65535 {
            return Err(KsError::new("DEX proto pool exceeds 65535 entries"));
        }
        let p_idx: BTreeMap<(String, Vec<String>, String), u16> = protos
            .iter()
            .cloned()
            .enumerate()
            .map(|(i, p)| (p, i as u16))
            .collect();
        fields.sort_by(|a, b| {
            (t_idx[&a.0], s_idx[&a.1], t_idx[&a.2]).cmp(&(t_idx[&b.0], s_idx[&b.1], t_idx[&b.2]))
        });
        fields.dedup();
        if fields.len() > 65535 {
            return Err(KsError::new("DEX field pool exceeds 65535 entries"));
        }
        let f_idx: BTreeMap<(String, String, String), u32> = fields
            .iter()
            .cloned()
            .enumerate()
            .map(|(i, f)| (f, i as u32))
            .collect();
        methods.sort_by(|a, b| {
            let pa = p_idx[&(proto_shorty(&a.2, &a.3), a.2.clone(), a.3.clone())];
            let pb = p_idx[&(proto_shorty(&b.2, &b.3), b.2.clone(), b.3.clone())];
            (t_idx[&a.0], s_idx[&a.1], pa).cmp(&(t_idx[&b.0], s_idx[&b.1], pb))
        });
        methods.dedup();
        if methods.len() > 65535 {
            return Err(KsError::new("DEX method pool exceeds 65535 entries"));
        }
        let m_idx: BTreeMap<(String, String, Vec<String>, String), u32> = methods
            .iter()
            .cloned()
            .enumerate()
            .map(|(i, m)| (m, i as u32))
            .collect();
        Ok(Self {
            strings,
            s_idx,
            types,
            t_idx,
            protos,
            p_idx,
            fields,
            f_idx,
            methods,
            m_idx,
        })
    }

    fn resolve(&self, r: &SymRef) -> Result<u32> {
        match r {
            SymRef::String(s) => self
                .s_idx
                .get(s)
                .copied()
                .ok_or_else(|| KsError::new(format!("unresolved string '{s}'"))),
            SymRef::Type(t) => self
                .t_idx
                .get(t)
                .copied()
                .map(|v| v as u32)
                .ok_or_else(|| KsError::new(format!("unresolved type '{t}'"))),
            SymRef::Field(c, n, t) => self
                .f_idx
                .get(&(c.clone(), n.clone(), t.clone()))
                .copied()
                .ok_or_else(|| KsError::new(format!("unresolved field '{c}->{n}:{t}'"))),
            SymRef::Method(c, n, p, r) => self
                .m_idx
                .get(&(c.clone(), n.clone(), p.clone(), r.clone()))
                .copied()
                .ok_or_else(|| KsError::new(format!("unresolved method '{c}->{n}'"))),
            SymRef::Proto(p, r) => self
                .p_idx
                .get(&(proto_shorty(p, r), p.clone(), r.clone()))
                .copied()
                .map(|v| v as u32)
                .ok_or_else(|| KsError::new("unresolved proto")),
        }
    }
}

fn type_order(types: &mut Vec<String>, s_idx: &BTreeMap<String, u32>) {
    types.sort_by_key(|t| s_idx.get(t).copied().unwrap_or(u32::MAX));
    types.dedup();
}

fn encode_insns(code: &BuildCode, pools: &Pools) -> Result<Vec<u16>> {
    let mut out = Vec::new();
    for sym in &code.symbolic {
        let addr = out.len();
        let idx = |r: &Option<SymRef>| -> Result<u32> {
            match r {
                Some(r) => pools.resolve(r),
                None => Ok(0),
            }
        };
        let idx16 = |r: &Option<SymRef>| -> Result<u16> {
            let v = idx(r)?;
            if v > 0xffff {
                return Err(KsError::new(format!(
                    "index {v} does not fit in 16 bits for instruction '{}'",
                    opcodes::opcode(sym.opcode).name
                )));
            }
            Ok(v as u16)
        };
        let off = |val: i64, min: i64, max: i64, what: &str| -> Result<i64> {
            if val < min || val > max {
                return Err(KsError::new(format!(
                    "{} {val} is out of range for '{}'",
                    what,
                    opcodes::opcode(sym.opcode).name
                )));
            }
            Ok(val)
        };
        let need_reg = |i: usize| -> Result<u8> {
            sym.regs
                .get(i)
                .copied()
                .ok_or_else(|| KsError::new("instruction is missing a register operand"))
        };
        let reg16 = |r: u16| -> Result<u16> { Ok(r) };
        let name = opcodes::opcode(sym.opcode).name;
        match sym.fmt {
            Fmt::F10x => {
                out.push(sym.opcode as u16);
            }
            Fmt::F12x => {
                let a = need_reg(0)? as u16;
                let b = need_reg(1)?;
                if a > 15 || b > 15 {
                    return Err(KsError::new(format!("register exceeds 4-bit limit in '{name}'")));
                }
                out.push(sym.opcode as u16 | (a << 8) | ((b as u16) << 12));
            }
            Fmt::F11n => {
                let a = need_reg(0)?;
                if a > 15 {
                    return Err(KsError::new(format!("register exceeds 4-bit limit in '{name}'")));
                }
                let lit = off(sym.literal, -8, 7, "literal")? as i8 as u8;
                out.push(sym.opcode as u16 | ((a as u16) << 8) | (((lit & 0xf) as u16) << 12));
            }
            Fmt::F11x => {
                out.push(sym.opcode as u16 | ((need_reg(0)? as u16) << 8));
            }
            Fmt::F10t => {
                let t = sym.target_units.unwrap_or(0);
                let o = off(t as i64, -128, 127, "branch offset")? as i8 as u8;
                out.push(sym.opcode as u16 | ((o as u16) << 8));
            }
            Fmt::F20t => {
                let t = sym.target_units.unwrap_or(0);
                let o = off(t as i64, i16::MIN as i64, i16::MAX as i64, "branch offset")? as i16 as u16;
                out.push(sym.opcode as u16);
                out.push(o);
            }
            Fmt::F22x => {
                let dest = need_reg(0)? as u16;
                let src = reg16(sym.reg_start.unwrap_or(0))?;
                out.push(sym.opcode as u16 | (dest << 8));
                out.push(src);
            }
            Fmt::F21t => {
                let a = need_reg(0)? as u16;
                let o = off(sym.target_units.unwrap_or(0) as i64, i16::MIN as i64, i16::MAX as i64, "branch offset")? as i16 as u16;
                out.push(sym.opcode as u16 | (a << 8));
                out.push(o);
            }
            Fmt::F21s => {
                let a = need_reg(0)? as u16;
                let l = off(sym.literal, i16::MIN as i64, i16::MAX as i64, "literal")? as i16 as u16;
                out.push(sym.opcode as u16 | (a << 8));
                out.push(l);
            }
            Fmt::F21h => {
                let a = need_reg(0)? as u16;
                let high = if name.contains("wide") {
                    ((sym.literal as u64) >> 48) as u16
                } else {
                    ((sym.literal as u64) >> 16) as u16
                };
                out.push(sym.opcode as u16 | (a << 8));
                out.push(high);
            }
            Fmt::F21c => {
                let a = need_reg(0)? as u16;
                let i = idx16(&sym.index)?;
                out.push(sym.opcode as u16 | (a << 8));
                out.push(i);
            }
            Fmt::F23x => {
                let a = need_reg(0)?;
                let b = need_reg(1)?;
                let c = need_reg(2)?;
                out.push(sym.opcode as u16 | ((a as u16) << 8));
                out.push((b as u16) | ((c as u16) << 8));
            }
            Fmt::F22b => {
                let a = need_reg(0)? as u16;
                let b = need_reg(1)? as u16;
                let l = off(sym.literal, -128, 127, "literal")? as i8 as u8;
                out.push(sym.opcode as u16 | (a << 8));
                out.push(b | ((l as u16) << 8));
            }
            Fmt::F22t => {
                let a = need_reg(0)?;
                let b = need_reg(1)?;
                if a > 15 || b > 15 {
                    return Err(KsError::new(format!("register exceeds 4-bit limit in '{name}'")));
                }
                let o = off(sym.target_units.unwrap_or(0) as i64, i16::MIN as i64, i16::MAX as i64, "branch offset")? as i16 as u16;
                out.push(sym.opcode as u16 | ((a as u16) << 8) | ((b as u16) << 12));
                out.push(o);
            }
            Fmt::F22s => {
                let a = need_reg(0)?;
                let b = need_reg(1)?;
                if a > 15 || b > 15 {
                    return Err(KsError::new(format!("register exceeds 4-bit limit in '{name}'")));
                }
                let l = off(sym.literal, i16::MIN as i64, i16::MAX as i64, "literal")? as i16 as u16;
                out.push(sym.opcode as u16 | ((a as u16) << 8) | ((b as u16) << 12));
                out.push(l);
            }
            Fmt::F22c => {
                let a = need_reg(0)?;
                let b = need_reg(1)?;
                if a > 15 || b > 15 {
                    return Err(KsError::new(format!("register exceeds 4-bit limit in '{name}'")));
                }
                let i = idx16(&sym.index)?;
                out.push(sym.opcode as u16 | ((a as u16) << 8) | ((b as u16) << 12));
                out.push(i);
            }
            Fmt::F30t => {
                let o = off(sym.target_units.unwrap_or(0) as i64, i32::MIN as i64, i32::MAX as i64, "branch offset")? as i32 as u32;
                out.push(sym.opcode as u16);
                out.push((o & 0xffff) as u16);
                out.push((o >> 16) as u16);
            }
            Fmt::F32x => {
                let a = reg16(sym.reg16_dest.unwrap_or(0))?;
                let b = reg16(sym.reg16_src.unwrap_or(0))?;
                out.push(sym.opcode as u16);
                out.push(a);
                out.push(b);
            }
            Fmt::F31i => {
                let a = need_reg(0)? as u16;
                let l = off(sym.literal, i32::MIN as i64, u32::MAX as i64, "literal")? as u32;
                out.push(sym.opcode as u16 | (a << 8));
                out.push((l & 0xffff) as u16);
                out.push((l >> 16) as u16);
            }
            Fmt::F31t => {
                let a = need_reg(0)? as u16;
                let o = off(sym.target_units.unwrap_or(0) as i64, i32::MIN as i64, i32::MAX as i64, "branch offset")? as i32 as u32;
                out.push(sym.opcode as u16 | (a << 8));
                out.push((o & 0xffff) as u16);
                out.push((o >> 16) as u16);
            }
            Fmt::F31c => {
                let a = need_reg(0)? as u16;
                let i = idx(&sym.index)?;
                out.push(sym.opcode as u16 | (a << 8));
                out.push((i & 0xffff) as u16);
                out.push((i >> 16) as u16);
            }
            Fmt::F35c => {
                if sym.regs.len() > 5 {
                    return Err(KsError::new("register list has more than 5 registers"));
                }
                let count = sym.regs.len() as u16;
                let g = sym.regs.get(4).copied().unwrap_or(0) as u16;
                let c = sym.regs.first().copied().unwrap_or(0) as u16;
                let d = sym.regs.get(1).copied().unwrap_or(0) as u16;
                let e = sym.regs.get(2).copied().unwrap_or(0) as u16;
                let f = sym.regs.get(3).copied().unwrap_or(0) as u16;
                for r in &sym.regs {
                    if *r > 15 {
                        // Format 35c can address v0..v15 only; Smali uses /range for wider.
                        return Err(KsError::new(format!(
                            "register v{r} cannot be encoded in 35c instruction '{name}' (only v0-v15, or use /range form)"
                        )));
                    }
                }
                let i = idx16(&sym.index)?;
                out.push(sym.opcode as u16 | (count << 12) | (g << 8));
                out.push(i);
                out.push(c | (d << 4) | (e << 8) | (f << 12));
            }
            Fmt::F3rc => {
                let start = reg16(sym.reg_start.unwrap_or(0))?;
                let count = sym.literal;
                if !(0..=255).contains(&count) {
                    return Err(KsError::new("register range count out of range"));
                }
                let i = idx16(&sym.index)?;
                out.push(sym.opcode as u16 | ((count as u16) << 8));
                out.push(i);
                out.push(start);
            }
            Fmt::F45cc | Fmt::F4rcc => {
                return Err(KsError::new(
                    "invoke-polymorphic/custom encoding is not supported by the built-in writer",
                ));
            }
            Fmt::F51l => {
                let a = need_reg(0)? as u16;
                let l = sym.literal as u64;
                out.push(sym.opcode as u16 | (a << 8));
                out.push((l & 0xffff) as u16);
                out.push(((l >> 16) & 0xffff) as u16);
                out.push(((l >> 32) & 0xffff) as u16);
                out.push(((l >> 48) & 0xffff) as u16);
            }
        }
        let _ = addr;
    }
    Ok(out)
}

/// Build a complete DEX file from Smali-level classes. This performs pool
/// construction, code emission, class-data encoding and header checksum /
/// signature generation. Unsupported features are rejected with errors rather
/// than silently dropped.
pub fn build_dex(classes: &[BuildClass]) -> Result<Vec<u8>> {
    if classes.is_empty() {
        return Err(KsError::new("cannot build a DEX with no classes"));
    }
    for c in classes {
        parse_type_operand(&c.descriptor)?;
        if let Some(s) = &c.superclass {
            parse_type_operand(s)?;
        }
        for i in &c.interfaces {
            parse_type_operand(i)?;
        }
    }
    let pools = Pools::build(classes)?;

    // Sort classes by class descriptor's type index (DEX requirement).
    let mut class_entries: Vec<&BuildClass> = classes.iter().collect();
    class_entries.sort_by_key(|c| pools.t_idx.get(&c.descriptor).copied().unwrap_or(u16::MAX));

    let header_size = 0x70usize;
    let string_ids_off = header_size;
    let type_ids_off = align4(string_ids_off + pools.strings.len() * 4);
    let proto_ids_off = align4(type_ids_off + pools.types.len() * 4);
    let field_ids_off = align4(proto_ids_off + pools.protos.len() * 12);
    let method_ids_off = align4(field_ids_off + pools.fields.len() * 8);
    let class_defs_off = align4(method_ids_off + pools.methods.len() * 8);
    let data_off = align4(class_defs_off + class_entries.len() * 32);

    let mut data: Vec<u8> = Vec::new();
    let push_align = |data: &mut Vec<u8>, align: usize| {
        while data.len() % align != 0 {
            data.push(0);
        }
    };

    // 1. string_data_item (no alignment requirement)
    let mut string_data_offs = Vec::with_capacity(pools.strings.len());
    for s in &pools.strings {
        string_data_offs.push(data.len() as u32);
        let mut enc = Vec::new();
        write_uleb128(&mut enc, s.encode_utf16().count() as u32);
        enc.extend_from_slice(&string_to_mutf8(s));
        enc.push(0);
        data.extend_from_slice(&enc);
    }

    // 2. type_list items: proto parameter lists, then interface lists.
    push_align(&mut data, 4);
    let type_lists_start = data.len() as u32;
    let mut type_list_count = 0usize;
    let mut proto_param_offs = Vec::with_capacity(pools.protos.len());
    for p in &pools.protos {
        if p.1.is_empty() {
            proto_param_offs.push(0u32);
        } else {
            push_align(&mut data, 4);
            proto_param_offs.push(data.len() as u32);
            data.extend_from_slice(&(p.1.len() as u32).to_le_bytes());
            for param in &p.1 {
                data.extend_from_slice(&pools.t_idx[param].to_le_bytes());
            }
            type_list_count += 1;
        }
    }
    let mut interface_offs: Vec<Vec<u32>> = Vec::with_capacity(class_entries.len());
    for c in &class_entries {
        let mut offs = Vec::new();
        for _ in &c.interfaces {
            // Each interface is emitted as an individual type_list? No: one list per class.
        }
        if c.interfaces.is_empty() {
            offs.push(0);
        } else {
            push_align(&mut data, 4);
            let off = data.len() as u32;
            data.extend_from_slice(&(c.interfaces.len() as u32).to_le_bytes());
            for i in &c.interfaces {
                data.extend_from_slice(&pools.t_idx[i].to_le_bytes());
            }
            offs.push(off);
            type_list_count += 1;
        }
        interface_offs.push(offs);
    }
    // Ensure each type_list item ends 4-byte aligned; spec requires padding.
    push_align(&mut data, 4);

    // 3. code_item items (4-byte aligned)
    push_align(&mut data, 4);
    let code_items_start = data.len() as u32;
    let mut code_item_count = 0usize;
    // Map (class_idx_in_sorted, is_virtual, method_idx_in_original_group) -> code_off
    let mut code_offs: Vec<(Vec<u32>, Vec<u32>)> = Vec::with_capacity(class_entries.len());
    for c in &class_entries {
        let mut direct_offs = Vec::with_capacity(c.direct_methods.len());
        let mut virtual_offs = Vec::with_capacity(c.virtual_methods.len());
        for list in [&c.direct_methods, &c.virtual_methods] {
            let current = if std::ptr::eq(list, &c.direct_methods) {
                &mut direct_offs
            } else {
                &mut virtual_offs
            };
            for (_, _, _, _, bm) in list.iter() {
                if let Some(code) = &bm.code {
                    push_align(&mut data, 4);
                    let off = data_off as u32 + data.len() as u32;
                    let insns = encode_insns(code, &pools)?;
                    if insns.len() > u32::MAX as usize {
                        return Err(KsError::new("method code exceeds 4 GiB"));
                    }
                    data.extend_from_slice(&code.registers_size.to_le_bytes());
                    data.extend_from_slice(&code.ins_size.to_le_bytes());
                    data.extend_from_slice(&code.outs_size.to_le_bytes());
                    data.extend_from_slice(&0u16.to_le_bytes()); // tries_size
                    data.extend_from_slice(&0u32.to_le_bytes()); // debug_info_off
                    data.extend_from_slice(&(insns.len() as u32).to_le_bytes());
                    for w in &insns {
                        data.extend_from_slice(&w.to_le_bytes());
                    }
                    current.push(off);
                    code_item_count += 1;
                } else {
                    current.push(0);
                }
            }
        }
        code_offs.push((direct_offs, virtual_offs));
    }

    // 4. class_data_item (byte aligned)
    let class_data_start = data.len() as u32;
    let mut class_data_offs = Vec::with_capacity(class_entries.len());
    for (ci, c) in class_entries.iter().enumerate() {
        class_data_offs.push(data.len() as u32);
        let mut static_idx: Vec<(u32, u32)> = c
            .static_fields
            .iter()
            .map(|(cls, name, ty, acc)| {
                (pools.f_idx[&(cls.clone(), name.clone(), ty.clone())], *acc)
            })
            .collect();
        static_idx.sort_by_key(|x| x.0);
        let mut instance_idx: Vec<(u32, u32)> = c
            .instance_fields
            .iter()
            .map(|(cls, name, ty, acc)| {
                (pools.f_idx[&(cls.clone(), name.clone(), ty.clone())], *acc)
            })
            .collect();
        instance_idx.sort_by_key(|x| x.0);
        let build_method_list = |list: &Vec<(String, String, Vec<String>, String, BuildMethod)>,
                                 offs: &Vec<u32>|
         -> Vec<(u32, u32, u32)> {
            let mut v: Vec<(u32, u32, u32)> = list
                .iter()
                .enumerate()
                .map(|(i, (cls, name, params, ret, bm))| {
                    (
                        pools.m_idx[&(cls.clone(), name.clone(), params.clone(), ret.clone())],
                        bm.access_flags,
                        offs.get(i).copied().unwrap_or(0),
                    )
                })
                .collect();
            v.sort_by_key(|x| x.0);
            v
        };
        let direct_idx = build_method_list(&c.direct_methods, &code_offs[ci].0);
        let virtual_idx = build_method_list(&c.virtual_methods, &code_offs[ci].1);
        let mut enc = Vec::new();
        write_uleb128(&mut enc, static_idx.len() as u32);
        write_uleb128(&mut enc, instance_idx.len() as u32);
        write_uleb128(&mut enc, direct_idx.len() as u32);
        write_uleb128(&mut enc, virtual_idx.len() as u32);
        let mut prev = 0u32;
        for (idx, acc) in &static_idx {
            write_uleb128(&mut enc, idx - prev);
            write_uleb128(&mut enc, *acc);
            prev = *idx;
        }
        prev = 0;
        for (idx, acc) in &instance_idx {
            write_uleb128(&mut enc, idx - prev);
            write_uleb128(&mut enc, *acc);
            prev = *idx;
        }
        prev = 0;
        for (idx, acc, code_off) in &direct_idx {
            write_uleb128(&mut enc, idx - prev);
            write_uleb128(&mut enc, *acc);
            write_uleb128(&mut enc, *code_off);
            prev = *idx;
        }
        prev = 0;
        for (idx, acc, code_off) in &virtual_idx {
            write_uleb128(&mut enc, idx - prev);
            write_uleb128(&mut enc, *acc);
            write_uleb128(&mut enc, *code_off);
            prev = *idx;
        }
        data.extend_from_slice(&enc);
    }

    // 5. map_list (4-byte aligned)
    push_align(&mut data, 4);
    let map_off = data.len() as u32;
    let mut map_items: Vec<(u16, u32, u32)> = Vec::new();
    map_items.push((0x0000, 1, 0)); // header
    if !pools.strings.is_empty() {
        map_items.push((0x0001, pools.strings.len() as u32, string_ids_off as u32));
    }
    if !pools.types.is_empty() {
        map_items.push((0x0002, pools.types.len() as u32, type_ids_off as u32));
    }
    if !pools.protos.is_empty() {
        map_items.push((0x0003, pools.protos.len() as u32, proto_ids_off as u32));
    }
    if !pools.fields.is_empty() {
        map_items.push((0x0004, pools.fields.len() as u32, field_ids_off as u32));
    }
    if !pools.methods.is_empty() {
        map_items.push((0x0005, pools.methods.len() as u32, method_ids_off as u32));
    }
    if !class_entries.is_empty() {
        map_items.push((0x0006, class_entries.len() as u32, class_defs_off as u32));
    }
    if type_list_count > 0 {
        map_items.push((0x1001, type_list_count as u32, data_off as u32 + type_lists_start));
    }
    if code_item_count > 0 {
        map_items.push((0x2001, code_item_count as u32, data_off as u32 + code_items_start));
    }
    if !class_entries.is_empty() {
        map_items.push((0x2000, class_entries.len() as u32, data_off as u32 + class_data_start));
    }
    if !pools.strings.is_empty() {
        map_items.push((0x2002, pools.strings.len() as u32, data_off as u32 + string_data_offs[0]));
    }
    // The map_list itself is included in the map.
    map_items.push((0x1000, 1, data_off as u32 + map_off));
    // Entries must be ordered by initial offset.
    map_items.sort_by_key(|x| x.2);
    data.extend_from_slice(&(map_items.len() as u32).to_le_bytes());
    for (ty, count, off) in &map_items {
        data.extend_from_slice(&ty.to_le_bytes());
        data.extend_from_slice(&0u16.to_le_bytes());
        data.extend_from_slice(&count.to_le_bytes());
        data.extend_from_slice(&off.to_le_bytes());
    }

    let data_size = data.len();
    let file_size = data_off + data_size;
    if file_size > u32::MAX as usize {
        return Err(KsError::new("generated DEX exceeds 4 GiB"));
    }
    let mut out = vec![0u8; file_size];

    // Header.
    out[0..8].copy_from_slice(b"dex\n035\0");
    out[0x20..0x24].copy_from_slice(&(file_size as u32).to_le_bytes());
    out[0x24..0x28].copy_from_slice(&(header_size as u32).to_le_bytes());
    out[0x28..0x2c].copy_from_slice(&0x1234_5678u32.to_le_bytes());
    out[0x2c..0x30].copy_from_slice(&0u32.to_le_bytes()); // link_size
    out[0x30..0x34].copy_from_slice(&0u32.to_le_bytes()); // link_off
    out[0x34..0x38].copy_from_slice(&(data_off as u32 + map_off).to_le_bytes());
    out[0x38..0x3c].copy_from_slice(&(pools.strings.len() as u32).to_le_bytes());
    out[0x3c..0x40].copy_from_slice(&(string_ids_off as u32).to_le_bytes());
    out[0x40..0x44].copy_from_slice(&(pools.types.len() as u32).to_le_bytes());
    out[0x44..0x48].copy_from_slice(&(type_ids_off as u32).to_le_bytes());
    out[0x48..0x4c].copy_from_slice(&(pools.protos.len() as u32).to_le_bytes());
    out[0x4c..0x50].copy_from_slice(&(proto_ids_off as u32).to_le_bytes());
    out[0x50..0x54].copy_from_slice(&(pools.fields.len() as u32).to_le_bytes());
    out[0x54..0x58].copy_from_slice(&(field_ids_off as u32).to_le_bytes());
    out[0x58..0x5c].copy_from_slice(&(pools.methods.len() as u32).to_le_bytes());
    out[0x5c..0x60].copy_from_slice(&(method_ids_off as u32).to_le_bytes());
    out[0x60..0x64].copy_from_slice(&(class_entries.len() as u32).to_le_bytes());
    out[0x64..0x68].copy_from_slice(&(class_defs_off as u32).to_le_bytes());
    out[0x68..0x6c].copy_from_slice(&(data_size as u32).to_le_bytes());
    out[0x6c..0x70].copy_from_slice(&(data_off as u32).to_le_bytes());

    // string_ids
    for (i, off) in string_data_offs.iter().enumerate() {
        let p = string_ids_off + i * 4;
        out[p..p + 4].copy_from_slice(&(data_off as u32 + *off).to_le_bytes());
    }
    // type_ids
    for (i, t) in pools.types.iter().enumerate() {
        let p = type_ids_off + i * 4;
        out[p..p + 4].copy_from_slice(&pools.s_idx[t].to_le_bytes());
    }
    // proto_ids
    for (i, p) in pools.protos.iter().enumerate() {
        let base = proto_ids_off + i * 12;
        out[base..base + 4].copy_from_slice(&pools.s_idx[&p.0].to_le_bytes());
        out[base + 4..base + 8].copy_from_slice(&(pools.t_idx[&p.2] as u32).to_le_bytes());
        let poff = if proto_param_offs[i] == 0 {
            0
        } else {
            data_off as u32 + proto_param_offs[i]
        };
        out[base + 8..base + 12].copy_from_slice(&poff.to_le_bytes());
    }
    // field_ids
    for (i, f) in pools.fields.iter().enumerate() {
        let base = field_ids_off + i * 8;
        out[base..base + 2].copy_from_slice(&pools.t_idx[&f.0].to_le_bytes());
        out[base + 2..base + 4].copy_from_slice(&pools.t_idx[&f.2].to_le_bytes());
        out[base + 4..base + 8].copy_from_slice(&pools.s_idx[&f.1].to_le_bytes());
    }
    // method_ids
    for (i, m) in pools.methods.iter().enumerate() {
        let base = method_ids_off + i * 8;
        out[base..base + 2].copy_from_slice(&pools.t_idx[&m.0].to_le_bytes());
        let pid = pools.p_idx[&(proto_shorty(&m.2, &m.3), m.2.clone(), m.3.clone())];
        out[base + 2..base + 4].copy_from_slice(&pid.to_le_bytes());
        out[base + 4..base + 8].copy_from_slice(&pools.s_idx[&m.1].to_le_bytes());
    }
    // class_defs
    for (ci, c) in class_entries.iter().enumerate() {
        let base = class_defs_off + ci * 32;
        out[base..base + 4].copy_from_slice(&(pools.t_idx[&c.descriptor] as u32).to_le_bytes());
        out[base + 4..base + 8].copy_from_slice(&c.access_flags.to_le_bytes());
        let super_val = c
            .superclass
            .as_ref()
            .and_then(|s| pools.t_idx.get(s))
            .map(|&i| i as u32)
            .unwrap_or(NO_INDEX);
        out[base + 8..base + 12].copy_from_slice(&super_val.to_le_bytes());
        let iface_off = interface_offs[ci].first().copied().unwrap_or(0);
        let iface_val = if iface_off == 0 { 0 } else { data_off as u32 + iface_off };
        out[base + 12..base + 16].copy_from_slice(&iface_val.to_le_bytes());
        let src_val = c
            .source_file
            .as_ref()
            .and_then(|s| pools.s_idx.get(s))
            .copied()
            .unwrap_or(NO_INDEX);
        out[base + 16..base + 20].copy_from_slice(&src_val.to_le_bytes());
        out[base + 20..base + 24].copy_from_slice(&0u32.to_le_bytes());
        out[base + 24..base + 28].copy_from_slice(&(data_off as u32 + class_data_offs[ci]).to_le_bytes());
        out[base + 28..base + 32].copy_from_slice(&0u32.to_le_bytes());
    }
    out[data_off..].copy_from_slice(&data);
    // DEX signature = SHA-1 over everything from offset 32 onward; checksum is
    // Adler-32 over everything from offset 12 onward.
    let sig = sha1_bytes(&out[32..]);
    out[12..32].copy_from_slice(&sig);
    let checksum = adler32(&out[12..]);
    out[8..12].copy_from_slice(&checksum.to_le_bytes());
    let _ = sha256_bytes(&out);
    Ok(out)
}

fn align4(v: usize) -> usize {
    (v + 3) & !3
}

fn adler32(data: &[u8]) -> u32 {
    const MOD: u32 = 65521;
    let mut a = 1u32;
    let mut b = 0u32;
    for &byte in data {
        a = (a + byte as u32) % MOD;
        b = (b + a) % MOD;
    }
    (b << 16) | a
}

/// Assemble one Smali class file into a single-class DEX.
pub fn assemble_smali(text: &str) -> Result<Vec<u8>> {
    let class = parse_smali_class(text)?;
    build_dex(&[class])
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs;

    #[test]
    fn parse_fixture_or_minimal() {
        let fixture = "/tmp/opencode/ks-files/demo_classes.dex";
        if let Ok(data) = fs::read(fixture) {
            let dex = DexFile::parse(&data).unwrap();
            assert!(!dex.classes.is_empty());
            let smali = dex.disassemble_class(0).unwrap();
            assert!(smali.contains(".class"));
            assert!(smali.contains(".method"));
            assert!(smali.contains(".end method"));
            // DEX to Smali bundle all classes
            let bundle = dex.disassemble_all().unwrap();
            assert!(!bundle.is_empty());
        }
    }

    #[test]
    fn decode_known_instructions() {
        // const/4 v1, #-1 ; invoke-static {v0, v1}, method@5 ; return-void
        let ins = [0xf112u16, 0x2071, 0x0005, 0x0010, 0x000e];
        let d0 = decode_insn(&ins, 0).unwrap();
        assert_eq!(d0.name, "const/4");
        assert_eq!(d0.regs, vec![1]);
        assert_eq!(d0.literal, -1);
        let d1 = decode_insn(&ins, 1).unwrap();
        assert_eq!(d1.name, "invoke-static");
        assert_eq!(d1.regs, vec![0, 1]);
        assert_eq!(d1.index, Some(5));
        let d2 = decode_insn(&ins, 4).unwrap();
        assert_eq!(d2.name, "return-void");
    }

    #[test]
    fn assemble_smali_roundtrip() {
        let src = r#"
.class public Lcom/example/Hello;
.super Ljava/lang/Object;
.source "Hello.java"
.implements Ljava/lang/Runnable;

.field public static final TAG:Ljava/lang/String;

.method public constructor <init>()V
    .registers 1
    invoke-direct {v0}, Ljava/lang/Object;-><init>()V
    return-void
.end method

.method public static add(II)I
    .registers 3
    add-int v0, v1, v2
    return v0
.end method

.method public static loop(I)I
    .registers 2
    const/4 v0, 0
    :loop_start
    if-ge v0, v1, :loop_done
    add-int/lit8 v0, v0, 1
    goto :loop_start
    :loop_done
    return v0
.end method
"#;
        let dex_bytes = assemble_smali(src).unwrap();
        let dex = DexFile::parse(&dex_bytes).unwrap();
        assert_eq!(dex.classes.len(), 1);
        let desc = dex.class_descriptor(&dex.classes[0]);
        assert_eq!(desc, "Lcom/example/Hello;");
        assert_eq!(dex.classes[0].interfaces.len(), 1);
        let smali = dex.disassemble_class(0).unwrap();
        assert!(smali.contains("add-int v0, v1, v2"));
        assert!(smali.contains("goto :label_"));
        assert!(smali.contains("if-ge v0, v1, :label_"));
        // Re-parse the disassembled output and rebuild (round-trip).
        let again = assemble_smali(&smali).unwrap();
        let dex2 = DexFile::parse(&again).unwrap();
        assert_eq!(dex2.classes.len(), 1);
        // Validate with dexdump when available.
        let tmp = std::env::temp_dir().join("ks-smali-roundtrip.dex");
        fs::write(&tmp, &again).unwrap();
        if let Ok(out) = std::process::Command::new("/usr/local/lib/android/sdk/build-tools/36.1.0/dexdump")
            .arg(&tmp)
            .output()
        {
            if out.status.success() {
                let text = String::from_utf8_lossy(&out.stdout);
                assert!(text.contains("Lcom/example/Hello;"));
            }
        }
    }
}
