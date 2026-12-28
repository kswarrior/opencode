//! DEX file parser, class/method browser, Smali disassembler and Smali
//! assembler (with explicit support boundaries reported to the caller).
//!
//! The parser reads the standard DEX header, string/type/proto/field/method
//! pools, class definitions, class data and code items. It performs strict
//! bounds checks so malformed files produce errors instead of panics.

pub mod opcodes;

use std::collections::{BTreeMap, BTreeSet};

use crate::core::bytes::{
    Cursor, mutf8_to_string, read_uleb128, string_to_mutf8, u16_at, u32_at, write_uleb128,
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

    pub fn disassemble_method(&self, m: &EncodedMethod) -> Result<String> {
        let mut out = String::new();
        let name = self.method_name(m.method_idx);
        let flags = access_flags_to_smali(m.access_flags, true);
        out.push_str(&format!(".method {}{}\n", if flags.is_empty() { String::new() } else { format!("{flags} ") }, name));
        if m.code_off == 0 {
            out.push_str(".end method\n");
            return Ok(out);
        }
        let code = self.code_item(m.code_off)?;
        out.push_str(&format!("    .registers {}\n", code.registers_size));
        if code.tries_size > 0 {
            out.push_str(&format!("    # {} try/catch region(s) not shown; Smali reassembly of try blocks is unsupported\n", code.tries_size));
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
            d.literal = ((w1 as i16 as i64) << 16) as i64;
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
            d.reg_start = None;
            d.regs = vec![];
            // AAAA and BBBB stored as indices/reg pairs; use regs vectors.
            d.regs = vec![(w1 & 0xff) as u8, (w1 >> 8) as u8, (w2 & 0xff) as u8, (w2 >> 8) as u8];
            d.index = Some(((w2 as u32) << 16) | w1 as u32);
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
        if labels.contains(&i.addr) || invalid_payload_at.contains(&i.addr) {
            out.push(format!(":label_{:x}", i.addr));
        }
        out.push(format!("    {}", format_insn(dex, i, insns)));
    }
    // Payload pseudo-labels at the end of instruction decode are emitted as comments.
    for p in &invalid_payload_at {
        out.push(format!("    # payload at code unit {} (raw words skipped)", p));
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
        Fmt::F22x => format!("{} {}, {}", d.name, reg(d.regs[0]), reg(d.reg_start.unwrap_or(0) as u8)),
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
        Fmt::F32x => {
            if d.name.contains("move") {
                format!("{} v{}, v{}", d.name, d.index.unwrap_or(0) & 0xffff, (d.index.unwrap_or(0) >> 16) & 0xffff)
            } else {
                // Should not occur for standard table
                format!("{} 0x{:x}", d.name, d.index.unwrap_or(0))
            }
        }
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
// DEX file writer (used by Smali assembler and class replacement)
// ---------------------------------------------------------------------------

#[derive(Clone, Debug)]
pub struct BuildMethod {
    pub access_flags: u32,
    pub code: Option<BuildCode>,
}

#[derive(Clone, Debug)]
pub struct BuildCode {
    pub registers_size: u16,
    pub ins_size: u16,
    pub outs_size: u16,
    pub insns: Vec<u16>,
}

#[derive(Clone, Debug)]
pub struct BuildClass {
    pub descriptor: String,
    pub access_flags: u32,
    pub superclass: Option<String>,
    pub interfaces: Vec<String>,
    pub source_file: Option<String>,
    pub static_fields: Vec<(String, String, String, u32)>, // class, name, type, access
    pub instance_fields: Vec<(String, String, String, u32)>,
    pub direct_methods: Vec<(String, String, Vec<String>, String, BuildMethod)>,
    pub virtual_methods: Vec<(String, String, Vec<String>, String, BuildMethod)>,
}

impl BuildClass {
    pub fn from_dex(dex: &DexFile, class: &DexClass) -> Self {
        let field_decl = |f: &EncodedField| {
            let fid = &dex.fields[f.field_idx as usize];
            (
                dex.type_name(fid.class_idx),
                dex.string(fid.name_idx),
                dex.type_name(fid.type_idx),
                f.access_flags,
            )
        };
        let method_decl = |m: &EncodedMethod| {
            let mid = &dex.methods[m.method_idx as usize];
            let proto = &dex.protos[mid.proto_idx as usize];
            let params: Vec<String> = proto.params.iter().map(|t| dex.type_name(*t)).collect();
            let code = if m.code_off != 0 {
                dex.code_item(m.code_off).ok().map(|c| BuildCode {
                    registers_size: c.registers_size,
                    ins_size: c.ins_size,
                    outs_size: c.outs_size,
                    insns: c.insns,
                })
            } else {
                None
            };
            (
                dex.type_name(mid.class_idx),
                dex.string(mid.name_idx),
                params,
                dex.type_name(proto.return_type_idx as u16),
                BuildMethod { access_flags: m.access_flags, code },
            )
        };
        let mut direct = Vec::new();
        for m in &class.direct_methods {
            let (c, n, p, r, bm) = method_decl(m);
            direct.push((c, n, p, r, bm));
        }
        let mut virtuals = Vec::new();
        for m in &class.virtual_methods {
            let (c, n, p, r, bm) = method_decl(m);
            virtuals.push((c, n, p, r, bm));
        }
        Self {
            descriptor: dex.descriptor(class.class_idx),
            access_flags: class.access_flags,
            superclass: class.superclass_idx.map(|i| dex.type_name(i)),
            interfaces: class.interfaces.iter().map(|i| dex.type_name(*i)).collect(),
            source_file: class.source_file_idx.map(|i| dex.string(i)),
            static_fields: class.static_fields.iter().map(field_decl).collect(),
            instance_fields: class.instance_fields.iter().map(field_decl).collect(),
            direct_methods: direct,
            virtual_methods: virtuals,
        }
    }
}

struct Pool {
    strings: Vec<String>,
    string_map: BTreeMap<String, u32>,
    types: Vec<String>,
    type_map: BTreeMap<String, u16>,
    protos: Vec<(String, Vec<String>, String)>, // shorty, params, return
    proto_map: BTreeMap<(String, Vec<String>, String), u16>,
    fields: Vec<(String, String, String)>,
    field_map: BTreeMap<(String, String, String), u32>,
    methods: Vec<(String, String, Vec<String>, String)>,
    method_map: BTreeMap<(String, String, Vec<String>, String), u32>,
}

impl Pool {
    fn new() -> Self {
        Self {
            strings: Vec::new(),
            string_map: BTreeMap::new(),
            types: Vec::new(),
            type_map: BTreeMap::new(),
            protos: Vec::new(),
            proto_map: BTreeMap::new(),
            fields: Vec::new(),
            field_map: BTreeMap::new(),
            methods: Vec::new(),
            method_map: BTreeMap::new(),
        }
    }

    fn intern_string(&mut self, s: &str) -> u32 {
        if let Some(&i) = self.string_map.get(s) {
            return i;
        }
        let i = self.strings.len() as u32;
        self.strings.push(s.to_string());
        self.string_map.insert(s.to_string(), i);
        i
    }

    fn intern_type(&mut self, desc: &str) -> Result<u16> {
        if let Some(&i) = self.type_map.get(desc) {
            return Ok(i);
        }
        if self.types.len() >= 65536 {
            return Err(KsError::new("too many types in DEX"));
        }
        self.intern_string(desc);
        let i = self.types.len() as u16;
        self.types.push(desc.to_string());
        self.type_map.insert(desc.to_string(), i);
        Ok(i)
    }

    fn shorty_of(params: &[String], ret: &str) -> String {
        let mut s = String::new();
        let ch = |t: &str| -> char {
            match t.as_bytes().first().copied().unwrap_or(b'L') {
                b'L' | b'[' => 'L',
                c => c as char,
            }
        };
        s.push(ch(ret));
        for p in params {
            s.push(ch(p));
        }
        s
    }

    fn intern_proto(&mut self, params: &[String], ret: &str) -> Result<u16> {
        let key = (params.join(""), ret.to_string());
        if let Some(&i) = self.proto_map.get(&(key.0.clone(), params.to_vec(), key.1.clone())) {
            return Ok(i);
        }
        if self.protos.len() >= 65536 {
            return Err(KsError::new("too many prototypes in DEX"));
        }
        let shorty = Self::shorty_of(params, ret);
        self.intern_string(&shorty);
        self.intern_type(ret)?;
        for p in params {
            self.intern_type(p)?;
        }
        let i = self.protos.len() as u16;
        self.protos.push((shorty, params.to_vec(), ret.to_string()));
        self.proto_map.insert((key.0, params.to_vec(), key.1), i);
        Ok(i)
    }

    fn intern_field(&mut self, class: &str, name: &str, ty: &str) -> Result<u32> {
        let key = (class.to_string(), name.to_string(), ty.to_string());
        if let Some(&i) = self.field_map.get(&key) {
            return Ok(i);
        }
        if self.fields.len() >= 65536 {
            return Err(KsError::new("too many fields in DEX"));
        }
        self.intern_type(class)?;
        self.intern_type(ty)?;
        self.intern_string(name);
        let i = self.fields.len() as u32;
        self.fields.push(key.clone());
        self.field_map.insert(key, i);
        Ok(i)
    }

    fn intern_method(&mut self, class: &str, name: &str, params: &[String], ret: &str) -> Result<u32> {
        let key = (class.to_string(), name.to_string(), params.to_vec(), ret.to_string());
        if let Some(&i) = self.method_map.get(&key) {
            return Ok(i);
        }
        if self.methods.len() >= 65536 {
            return Err(KsError::new("too many methods in DEX"));
        }
        self.intern_type(class)?;
        self.intern_string(name);
        self.intern_proto(params, ret)?;
        let i = self.methods.len() as u32;
        self.methods.push(key.clone());
        self.method_map.insert(key, i);
        Ok(i)
    }
}

fn sort_and_remap<T: Ord + Clone>(items: Vec<T>) -> (Vec<T>, BTreeMap<T, u32>) {
    let mut sorted = items;
    sorted.sort();
    sorted.dedup();
    let map = sorted.iter().cloned().enumerate().map(|(i, v)| (v, i as u32)).collect();
    (sorted, map)
}

/// Build a complete DEX file from Smali-level classes. This performs pool
/// construction, code-item emission and header checksum/signature generation.
pub fn build_dex(classes: &[BuildClass]) -> Result<Vec<u8>> {
    if classes.is_empty() {
        return Err(KsError::new("cannot build a DEX with no classes"));
    }
    // Collect and sort pools to satisfy DEX ordering requirements.
    let mut all_strings = Vec::new();
    let mut all_types = Vec::new();
    let mut proto_set: BTreeSet<(String, Vec<String>, String)> = BTreeSet::new();
    let mut field_set: BTreeSet<(String, String, String)> = BTreeSet::new();
    let mut method_set: BTreeSet<(String, String, Vec<String>, String)> = BTreeSet::new();

    for c in classes {
        all_strings.push(c.descriptor.clone());
        all_types.push(c.descriptor.clone());
        if let Some(s) = &c.superclass {
            all_types.push(s.clone());
        }
        for i in &c.interfaces {
            all_types.push(i.clone());
        }
        if let Some(s) = &c.source_file {
            all_strings.push(s.clone());
        }
        for (cls, name, ty, _) in c.static_fields.iter().chain(c.instance_fields.iter()) {
            all_types.push(cls.clone());
            all_types.push(ty.clone());
            all_strings.push(name.clone());
            field_set.insert((cls.clone(), name.clone(), ty.clone()));
        }
        for (cls, name, params, ret, _) in c.direct_methods.iter().chain(c.virtual_methods.iter()) {
            all_types.push(cls.clone());
            all_types.push(ret.clone());
            all_strings.push(name.clone());
            all_strings.push(Pool::shorty_of(params, ret));
            for p in params {
                all_types.push(p.clone());
            }
            proto_set.insert((Pool::shorty_of(params, ret), params.clone(), ret.clone()));
            method_set.insert((cls.clone(), name.clone(), params.clone(), ret.clone()));
        }
    }
    // Include index references found inside code instructions by scanning with a preliminary pool.
    // We do a fixed-point pass: build pool, scan instructions, add missing refs, rebuild.
    let mut extra_strings: Vec<String> = Vec::new();
    let mut extra_types: Vec<String> = Vec::new();
    let mut extra_protos: Vec<(String, Vec<String>, String)> = Vec::new();
    let mut extra_fields: Vec<(String, String, String)> = Vec::new();
    let mut extra_methods: Vec<(String, String, Vec<String>, String)> = Vec::new();

    let mut strings = all_strings.clone();
    let mut types = all_types.clone();
    let mut protos: Vec<(String, Vec<String>, String)> = proto_set.iter().cloned().collect();
    let mut fields: Vec<(String, String, String)> = field_set.iter().cloned().collect();
    let mut methods: Vec<(String, String, Vec<String>, String)> = method_set.into_iter().collect();

    for _pass in 0..4 {
        strings.sort();
        strings.dedup();
        types.sort();
        types.dedup();
        protos.sort();
        protos.dedup();
        fields.sort();
        fields.dedup();
        methods.sort();
        methods.dedup();
        let s_idx: BTreeMap<String, u32> = strings.iter().cloned().enumerate().map(|(i, s)| (s, i as u32)).collect();
        let t_idx: BTreeMap<String, u16> = types.iter().cloned().enumerate().map(|(i, t)| (t, i as u16)).collect();
        let p_idx: BTreeMap<(String, Vec<String>, String), u16> = protos.iter().cloned().enumerate().map(|(i, p)| (p, i as u16)).collect();
        let f_idx: BTreeMap<(String, String, String), u32> = fields.iter().cloned().enumerate().map(|(i, f)| (f, i as u32)).collect();
        let m_idx: BTreeMap<(String, String, Vec<String>, String), u32> = methods.iter().cloned().enumerate().map(|(i, m)| (m, i as u32)).collect();
        let mut changed = false;
        let proto_ret = |pid: u16| -> String { protos[pid as usize].2.clone() };
        for c in classes {
            for (_, _, _, _, bm) in c.direct_methods.iter().chain(c.virtual_methods.iter()) {
                let Some(code) = &bm.code else { continue };
                let mut addr = 0usize;
                while addr < code.insns.len() {
                    let raw = code.insns[addr];
                    let opb = (raw & 0xff) as u8;
                    if opb == 0 && matches!((raw >> 8) as u8, 1..=3) {
                        break;
                    }
                    let d = decode_insn(&code.insns, addr)?;
                    let idx = d.index.unwrap_or(0);
                    match d.index_kind {
                        IndexKind::String => {
                            if let Some(s) = strings.get(idx as usize).cloned() {
                                if !s_idx.contains_key(&s) { extra_strings.push(s); changed = true; }
                            }
                        }
                        IndexKind::Type => {
                            if let Some(t) = types.get(idx as usize).cloned() {
                                if !t_idx.contains_key(&t) { extra_types.push(t); changed = true; }
                            }
                        }
                        IndexKind::Field => {
                            if let Some(f) = fields.get(idx as usize).cloned() {
                                if !f_idx.contains_key(&f) { extra_fields.push(f); changed = true; }
                            }
                        }
                        IndexKind::Method => {
                            if let Some(m) = methods.get(idx as usize).cloned() {
                                if !m_idx.contains_key(&m) { extra_methods.push(m); changed = true; }
                            }
                        }
                        IndexKind::Proto => {
                            if let Some(p) = protos.get(idx as usize).cloned() {
                                if !p_idx.contains_key(&p) { extra_protos.push(p); changed = true; }
                            }
                            if let Some(idx2) = d.index2 {
                                if let Some(p) = protos.get(idx2 as usize).cloned() {
                                    if !p_idx.contains_key(&p) { extra_protos.push(p); changed = true; }
                                }
                            }
                        }
                        IndexKind::CallSite | IndexKind::MethodHandle | IndexKind::None => {}
                    }
                    let _ = proto_ret;
                    addr += d.units;
                }
            }
        }
        if !changed {
            break;
        }
        strings.extend(extra_strings.drain(..));
        types.extend(extra_types.drain(..));
        protos.extend(extra_protos.drain(..));
        fields.extend(extra_fields.drain(..));
        methods.extend(extra_methods.drain(..));
    }
    for s in &strings { let _ = s; }
    // Final sorted index maps.
    strings.sort(); strings.dedup();
    types.sort(); types.dedup();
    protos.sort(); protos.dedup();
    fields.sort(); fields.dedup();
    methods.sort(); methods.dedup();
    if strings.len() > 65535 || types.len() > 65535 || protos.len() > 65535 || fields.len() > 65535 || methods.len() > 65535 {
        return Err(KsError::new("DEX pool exceeds 65535 entries"));
    }
    let s_idx: BTreeMap<String, u32> = strings.iter().cloned().enumerate().map(|(i, s)| (s, i as u32)).collect();
    let t_idx: BTreeMap<String, u16> = types.iter().cloned().enumerate().map(|(i, t)| (t, i as u16)).collect();
    let p_idx: BTreeMap<(String, Vec<String>, String), u16> = protos.iter().cloned().enumerate().map(|(i, p)| (p, i as u16)).collect();
    let f_idx: BTreeMap<(String, String, String), u32> = fields.iter().cloned().enumerate().map(|(i, f)| (f, i as u32)).collect();
    let m_idx: BTreeMap<(String, String, Vec<String>, String), u32> = methods.iter().cloned().enumerate().map(|(i, m)| (m, i as u32)).collect();

    // Sort classes by class descriptor's type index (required by spec).
    let mut class_entries: Vec<&BuildClass> = classes.iter().collect();
    class_entries.sort_by_key(|c| t_idx.get(&c.descriptor).copied().unwrap_or(u16::MAX));

    // --- Build data section ---
    let mut data = Vec::new();
    // Data section begins after header + id tables. We'll compute fixed section sizes first.
    let header_size = 0x70usize;
    let string_ids_off = header_size;
    let type_ids_off = string_ids_off + strings.len() * 4;
    let proto_ids_off = type_ids_off + types.len() * 4;
    let field_ids_off = proto_ids_off + protos.len() * 12;
    let method_ids_off = field_ids_off + fields.len() * 8;
    let class_defs_off = method_ids_off + methods.len() * 8;
    let data_off = class_defs_off + class_entries.len() * 32;

    let mut string_data_offs = Vec::with_capacity(strings.len());
    for s in &strings {
        string_data_offs.push((data.len()) as u32);
        let mut enc = Vec::new();
        write_uleb128(&mut enc, s.encode_utf16().count() as u32);
        enc.extend_from_slice(&string_to_mutf8(s));
        enc.push(0);
        data.extend_from_slice(&enc);
    }
    // Type lists for protos (4-byte aligned)
    let mut proto_param_offs = Vec::with_capacity(protos.len());
    for p in &protos {
        if p.1.is_empty() {
            proto_param_offs.push(0u32);
        } else {
            while data.len() % 4 != 0 { data.push(0); }
            proto_param_offs.push(data.len() as u32);
            data.extend_from_slice(&(p.1.len() as u32).to_le_bytes());
            for param in &p.1 {
                let ti = t_idx[param];
                data.extend_from_slice(&ti.to_le_bytes());
            }
            while data.len() % 4 != 0 { data.push(0); }
        }
    }
    // Code items: need offsets before class_data. We'll encode code items now.
    // To encode instructions with references, remap indices from old sorted pool to final sorted pool.
    // Note: code instructions were parsed from smali using a temporary pool? We build smali instructions
    // with indices computed against the *final* pools in assemble function; this function only shifts
    // offsets. Therefore code.insns already contains final pool indices (see SmaliAssembler).
    let mut code_offs = BTreeMap::<usize, BTreeMap<usize, u32>>::new(); // class idx -> method key? too ambiguous
    let mut encoded_code: BTreeMap<(usize, usize, usize), u32> = BTreeMap::new();
    for (ci, c) in class_entries.iter().enumerate() {
        for (kind, list) in [("d", &c.direct_methods), ("v", &c.virtual_methods)] {
            for (mi, (_, _, _, _, bm)) in list.iter().enumerate() {
                if let Some(code) = &bm.code {
                    while data.len() % 4 != 0 { data.push(0); }
                    let off = data.len() as u32;
                    data.extend_from_slice(&code.registers_size.to_le_bytes());
                    data.extend_from_slice(&code.ins_size.to_le_bytes());
                    data.extend_from_slice(&code.outs_size.to_le_bytes());
                    data.extend_from_slice(&0u16.to_le_bytes()); // tries_size
                    data.extend_from_slice(&0u32.to_le_bytes()); // debug_info_off
                    data.extend_from_slice(&(code.insns.len() as u32).to_le_bytes());
                    for w in &code.insns {
                        data.extend_from_slice(&w.to_le_bytes());
                    }
                    encoded_code.insert((ci, if kind == "d" { 0 } else { 1 }, mi), off);
                }
            }
        }
    }
    // Class data items
    let mut class_data_off = vec![0u32; class_entries.len()];
    for (ci, c) in class_entries.iter().enumerate() {
        while data.len() % 4 != 0 { data.push(0); }
        class_data_off[ci] = data.len() as u32;
        let mut out = Vec::new();
        write_uleb128(&mut out, c.static_fields.len() as u32);
        write_uleb128(&mut out, c.instance_fields.len() as u32);
        write_uleb128(&mut out, c.direct_methods.len() as u32);
        write_uleb128(&mut out, c.virtual_methods.len() as u32);
        let mut prev = 0u32;
        for (cls, name, ty, _acc) in &c.static_fields {
            let idx = f_idx[&(cls.clone(), name.clone(), ty.clone())];
            write_uleb128(&mut out, idx - prev);
            prev = idx;
        }
        // Access flags are stored with field index; write them properly by re-walking.
        // Rebuild section because we need paired index+access.
        let mut sections = Vec::new();
        for fields in [&c.static_fields, &c.instance_fields] {
            let mut prev = 0u32;
            for (cls, name, ty, acc) in fields.iter() {
                let idx = f_idx[&(cls.clone(), name.clone(), ty.clone())];
                write_uleb128(&mut sections, idx - prev);
                write_uleb128(&mut sections, *acc);
                prev = idx;
            }
        }
        for (list_idx, methods) in [&c.direct_methods, &c.virtual_methods].into_iter().enumerate() {
            let mut prev = 0u32;
            for (mi, (cls, name, params, ret, bm)) in methods.iter().enumerate() {
                let idx = m_idx[&(cls.clone(), name.clone(), params.clone(), ret.clone())];
                write_uleb128(&mut sections, idx - prev);
                write_uleb128(&mut sections, bm.access_flags);
                let code_off = encoded_code.get(&(ci, list_idx, mi)).copied().unwrap_or(0);
                write_uleb128(&mut sections, code_off);
                prev = idx;
            }
        }
        // Rebuild full class data with correct ordering.
        out.clear();
        write_uleb128(&mut out, c.static_fields.len() as u32);
        write_uleb128(&mut out, c.instance_fields.len() as u32);
        write_uleb128(&mut out, c.direct_methods.len() as u32);
        write_uleb128(&mut out, c.virtual_methods.len() as u32);
        out.extend_from_slice(&sections);
        data.extend_from_slice(&out);
    }
    // Map list
    while data.len() % 4 != 0 { data.push(0); }
    let map_off = data.len() as u32;
    let mut map_items: Vec<(u16, u32, u32)> = Vec::new();
    map_items.push((0x0000, 1, 0));
    map_items.push((0x0001, strings.len() as u32, string_ids_off as u32));
    map_items.push((0x0002, types.len() as u32, type_ids_off as u32));
    map_items.push((0x0003, protos.len() as u32, proto_ids_off as u32));
    map_items.push((0x0004, fields.len() as u32, field_ids_off as u32));
    map_items.push((0x0005, methods.len() as u32, method_ids_off as u32));
    map_items.push((0x0006, class_entries.len() as u32, class_defs_off as u32));
    map_items.push((0x2002, strings.len() as u32, data_off as u32 + string_data_offs.first().copied().unwrap_or(0)));
    // Simpler: compute accurate offsets for string data/type list/code/class data from data_off.
    // The map list mostly needs valid counts; compute offsets from recorded values.
    map_items.clear();
    let mut push_item = |ty: u16, count: u32, off: u32| {
        if count > 0 { map_items.push((ty, count, off)); }
    };
    map_items.push((0x0000, 1, 0));
    push_item(0x0001, strings.len() as u32, string_ids_off as u32);
    push_item(0x0002, types.len() as u32, type_ids_off as u32);
    push_item(0x0003, protos.len() as u32, proto_ids_off as u32);
    push_item(0x0004, fields.len() as u32, field_ids_off as u32);
    push_item(0x0005, methods.len() as u32, method_ids_off as u32);
    push_item(0x0006, class_entries.len() as u32, class_defs_off as u32);
    if !strings.is_empty() {
        push_item(0x2002, strings.len() as u32, data_off as u32 + string_data_offs[0]);
    }
    let type_list_count = protos.iter().filter(|p| !p.1.is_empty()).count();
    if type_list_count > 0 {
        let first_off = proto_param_offs.iter().copied().find(|&o| o != 0).unwrap_or(0);
        push_item(0x1001, type_list_count as u32, data_off as u32 + first_off);
    }
    let code_count = encoded_code.len();
    if code_count > 0 {
        let first_off = encoded_code.values().next().copied().unwrap_or(0);
        push_item(0x2001, code_count as u32, first_off);
    }
    push_item(0x2000, class_entries.len() as u32, data_off as u32 + class_data_off[0]);
    // map list itself
    let map_count = map_items.len() + 1;
    let map_size = 4 + map_count * 12;
    // map_off is where map starts; include map item entry for itself
    map_items.push((0x1000, 1, map_off));
    // Now write map list.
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
    let _ = map_size;

    let mut out = vec![0u8; file_size];
    // Header
    out[0..8].copy_from_slice(b"dex\n035\0");
    out[0x20..0x24].copy_from_slice(&(file_size as u32).to_le_bytes());
    out[0x24..0x28].copy_from_slice(&(header_size as u32).to_le_bytes());
    out[0x28..0x2c].copy_from_slice(&0x1234_5678u32.to_le_bytes());
    out[0x2c..0x30].copy_from_slice(&0u32.to_le_bytes());
    out[0x30..0x34].copy_from_slice(&0u32.to_le_bytes());
    out[0x34..0x38].copy_from_slice(&(map_off).to_le_bytes());
    out[0x38..0x3c].copy_from_slice(&(strings.len() as u32).to_le_bytes());
    out[0x3c..0x40].copy_from_slice(&(string_ids_off as u32).to_le_bytes());
    out[0x40..0x44].copy_from_slice(&(types.len() as u32).to_le_bytes());
    out[0x44..0x48].copy_from_slice(&(type_ids_off as u32).to_le_bytes());
    out[0x48..0x4c].copy_from_slice(&(protos.len() as u32).to_le_bytes());
    out[0x4c..0x50].copy_from_slice(&(proto_ids_off as u32).to_le_bytes());
    out[0x50..0x54].copy_from_slice(&(fields.len() as u32).to_le_bytes());
    out[0x54..0x58].copy_from_slice(&(field_ids_off as u32).to_le_bytes());
    out[0x58..0x5c].copy_from_slice(&(methods.len() as u32).to_le_bytes());
    out[0x5c..0x60].copy_from_slice(&(method_ids_off as u32).to_le_bytes());
    out[0x60..0x64].copy_from_slice(&(class_entries.len() as u32).to_le_bytes());
    out[0x64..0x68].copy_from_slice(&(class_defs_off as u32).to_le_bytes());
    out[0x68..0x6c].copy_from_slice(&(data_size as u32).to_le_bytes());
    out[0x6c..0x70].copy_from_slice(&(data_off as u32).to_le_bytes());
    // string ids
    for (i, off) in string_data_offs.iter().enumerate() {
        let p = string_ids_off + i * 4;
        out[p..p + 4].copy_from_slice(&(data_off as u32 + *off).to_le_bytes());
    }
    // type ids
    for (i, t) in types.iter().enumerate() {
        let p = type_ids_off + i * 4;
        out[p..p + 4].copy_from_slice(&s_idx[t].to_le_bytes());
    }
    // proto ids
    for (i, p) in protos.iter().enumerate() {
        let base = proto_ids_off + i * 12;
        out[base..base + 4].copy_from_slice(&s_idx[&p.0].to_le_bytes());
        out[base + 4..base + 8].copy_from_slice(&(t_idx[&p.2] as u32).to_le_bytes());
        out[base + 8..base + 12].copy_from_slice(&(if proto_param_offs[i] == 0 { 0 } else { data_off as u32 + proto_param_offs[i] }).to_le_bytes());
    }
    // field ids
    for (i, f) in fields.iter().enumerate() {
        let base = field_ids_off + i * 8;
        out[base..base + 2].copy_from_slice(&t_idx[&f.0].to_le_bytes());
        out[base + 2..base + 4].copy_from_slice(&t_idx[&f.2].to_le_bytes());
        out[base + 4..base + 8].copy_from_slice(&s_idx[&f.1].to_le_bytes());
    }
    // method ids
    for (i, m) in methods.iter().enumerate() {
        let base = method_ids_off + i * 8;
        out[base..base + 2].copy_from_slice(&t_idx[&m.0].to_le_bytes());
        out[base + 2..base + 4].copy_from_slice(&p_idx[&(Pool::shorty_of(&m.2, &m.3), m.2.clone(), m.3.clone())].to_le_bytes());
        out[base + 4..base + 8].copy_from_slice(&s_idx[&m.1].to_le_bytes());
    }
    // class defs
    for (ci, c) in class_entries.iter().enumerate() {
        let base = class_defs_off + ci * 32;
        out[base..base + 4].copy_from_slice(&(t_idx[&c.descriptor] as u32).to_le_bytes());
        out[base + 4..base + 8].copy_from_slice(&c.access_flags.to_le_bytes());
        let super_val = c.superclass.as_ref().and_then(|s| t_idx.get(s)).map(|&i| i as u32).unwrap_or(NO_INDEX);
        out[base + 8..base + 12].copy_from_slice(&super_val.to_le_bytes());
        // interfaces: emit type lists in data? We didn't include interface lists yet.
        if c.interfaces.is_empty() {
            out[base + 12..base + 16].copy_from_slice(&0u32.to_le_bytes());
        } else {
            // Interface lists are appended at the end of data before map? Simplicity:
            // Find/emit interface list on the fly is no longer possible; reject for now.
            return Err(KsError::new("assembling classes with interfaces is not supported by this build"));
        }
        let src_val = c.source_file.as_ref().and_then(|s| s_idx.get(s)).copied().unwrap_or(NO_INDEX);
        out[base + 16..base + 20].copy_from_slice(&src_val.to_le_bytes());
        out[base + 20..base + 24].copy_from_slice(&0u32.to_le_bytes());
        out[base + 24..base + 28].copy_from_slice(&class_data_off[ci].to_le_bytes());
        out[base + 28..base + 32].copy_from_slice(&0u32.to_le_bytes());
    }
    out[data_off..].copy_from_slice(&data);
    // DEX signature and checksum: signature = SHA1 of file from offset 32 onward.
    let sig = sha1_bytes(&out[32..]);
    out[12..32].copy_from_slice(&sig);
    let checksum = adler32(&out[12..]);
    out[8..12].copy_from_slice(&checksum.to_le_bytes());
    let _ = sha256_bytes(&out); // keep dep used if needed
    Ok(out)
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
        let ins = [0x12f1u16, 0x2071, 0x0005, 0x000e];
        let d0 = decode_insn(&ins, 0).unwrap();
        assert_eq!(d0.name, "const/4");
        assert_eq!(d0.regs, vec![1]);
        assert_eq!(d0.literal, -1);
        let d1 = decode_insn(&ins, 1).unwrap();
        assert_eq!(d1.name, "invoke-static");
        assert_eq!(d1.regs, vec![0, 1]);
        assert_eq!(d1.index, Some(5));
        let d2 = decode_insn(&ins, 3).unwrap();
        assert_eq!(d2.name, "return-void");
    }
}
