//! Android resources.arsc (ResTable) inspector and global string editor.
//! Parses packages, types, keys and values; supports editing the global string
//! pool in place (rebuilding the pool chunk and table header size while leaving
//! package-relative offsets valid).

use crate::core::bytes::{put_u32, u16_at, u32_at};
use crate::core::error::{KsError, Result};
use crate::engines::apk::axml::{parse_string_pool, write_string_pool};

pub const RES_TABLE_TYPE: u16 = 0x0002;
pub const RES_STRING_POOL_TYPE: u16 = 0x0001;
pub const RES_TABLE_PACKAGE_TYPE: u16 = 0x0200;
pub const RES_TABLE_TYPE_TYPE: u16 = 0x0201;
pub const RES_TABLE_TYPE_SPEC_TYPE: u16 = 0x0202;
pub const NO_ENTRY: u32 = 0xffff_ffff;

pub const TYPE_NULL: u8 = 0x00;
pub const TYPE_REFERENCE: u8 = 0x01;
pub const TYPE_ATTRIBUTE: u8 = 0x02;
pub const TYPE_STRING: u8 = 0x03;
pub const TYPE_FLOAT: u8 = 0x04;
pub const TYPE_DIMENSION: u8 = 0x05;
pub const TYPE_FRACTION: u8 = 0x06;
pub const TYPE_INT_DEC: u8 = 0x10;
pub const TYPE_INT_HEX: u8 = 0x11;
pub const TYPE_INT_BOOLEAN: u8 = 0x12;

#[derive(Clone, Debug)]
pub struct ResourceEntry {
    pub package: String,
    pub type_name: String,
    pub name: String,
    pub value_type: u8,
    pub value: String,
    pub string_index: Option<u32>,
    pub is_complex: bool,
}

impl ResourceEntry {
    pub fn full_name(&self) -> String {
        format!("{}/{}", self.type_name, self.name)
    }

    pub fn value_type_name(&self) -> &'static str {
        value_type_name(self.value_type)
    }
}

pub fn value_type_name(t: u8) -> &'static str {
    match t {
        TYPE_NULL => "null",
        TYPE_REFERENCE => "reference",
        TYPE_ATTRIBUTE => "attribute",
        TYPE_STRING => "string",
        TYPE_FLOAT => "float",
        TYPE_DIMENSION => "dimension",
        TYPE_FRACTION => "fraction",
        TYPE_INT_DEC => "int",
        TYPE_INT_HEX => "hex",
        TYPE_INT_BOOLEAN => "bool",
        0x1c..=0x1f => "color",
        _ => "other",
    }
}

#[derive(Clone, Debug)]
pub struct ArscTable {
    data: Vec<u8>,
    top_header_size: usize,
    global_pool_offset: usize,
    global_pool_end: usize,
    pub global_strings: Vec<String>,
    pub entries: Vec<ResourceEntry>,
    pub packages: Vec<String>,
}

impl ArscTable {
    pub fn parse(data: &[u8]) -> Result<Self> {
        if data.len() < 12 {
            return Err(KsError::new("resources.arsc is too small"));
        }
        let top_type = u16_at(data, 0)?;
        let top_header_size = u16_at(data, 2)? as usize;
        let top_size = u32_at(data, 4)? as usize;
        if top_type != RES_TABLE_TYPE {
            return Err(KsError::new(format!("not a resources.arsc table (chunk type 0x{top_type:04x})")));
        }
        if top_header_size < 12 || top_size < top_header_size || top_size > data.len() {
            return Err(KsError::new("resources.arsc header is out of range"));
        }
        let data = &data[..top_size];
        let mut offset = top_header_size;
        if offset + 8 > top_size || u16_at(data, offset)? != RES_STRING_POOL_TYPE {
            return Err(KsError::new("resources.arsc is missing its global string pool"));
        }
        let pool_size = u32_at(data, offset + 4)? as usize;
        if pool_size < 28 || offset + pool_size > top_size {
            return Err(KsError::new("resources.arsc global string pool is out of range"));
        }
        let global_strings = parse_string_pool(&data[offset..offset + pool_size])?;
        let global_pool_offset = offset;
        let global_pool_end = offset + pool_size;

        let mut entries = Vec::new();
        let mut packages = Vec::new();
        let mut p = global_pool_end;
        while p + 8 <= top_size {
            let ctype = u16_at(data, p)?;
            let chdr = u16_at(data, p + 2)? as usize;
            let csize = u32_at(data, p + 4)? as usize;
            if chdr < 8 || csize < chdr || p + csize > top_size {
                break;
            }
            if ctype == RES_TABLE_PACKAGE_TYPE {
                parse_package(&data[p..p + csize], &global_strings, &mut packages, &mut entries);
            }
            p += csize;
        }

        Ok(Self {
            data: data.to_vec(),
            top_header_size,
            global_pool_offset,
            global_pool_end,
            global_strings,
            entries,
            packages,
        })
    }

    /// Rebuild the archive after replacing one global string. All resource
    /// entries referencing the string index keep pointing at the same index.
    pub fn set_global_string(&mut self, index: usize, value: &str) -> Result<Vec<u8>> {
        if index >= self.global_strings.len() {
            return Err(KsError::new(format!("string index {index} is out of range")));
        }
        self.global_strings[index] = value.to_string();
        let pool = write_string_pool(&self.global_strings)?;
        let mut out = Vec::with_capacity(self.data.len() + pool.len());
        out.extend_from_slice(&self.data[..self.global_pool_offset]);
        out.extend_from_slice(&pool);
        out.extend_from_slice(&self.data[self.global_pool_end..]);
        let new_len = u32::try_from(out.len()).map_err(|_| KsError::new("resources.arsc exceeds 4 GiB"))?;
        if out.len() < 8 {
            return Err(KsError::new("corrupt table"));
        }
        let size_bytes = new_len.to_le_bytes();
        out[4..8].copy_from_slice(&size_bytes);
        // Update in-memory representation for subsequent edits.
        self.data = out.clone();
        self.global_pool_end = self.global_pool_offset + pool.len();
        // Resource entry values that referenced the old text need refreshing.
        for e in &mut self.entries {
            if e.string_index == Some(index as u32) {
                e.value = value.to_string();
            }
        }
        Ok(out)
    }

    pub fn string_entries(&self) -> Vec<&ResourceEntry> {
        self.entries.iter().filter(|e| e.string_index.is_some()).collect()
    }

    pub fn table(&self) -> &[u8] {
        &self.data
    }

    pub fn top_header_size(&self) -> usize {
        self.top_header_size
    }
}

fn parse_package(chunk: &[u8], global_strings: &[String], packages: &mut Vec<String>, entries: &mut Vec<ResourceEntry>) {
    if chunk.len() < 284 {
        return;
    }
    let header_size = u16_at(chunk, 2).unwrap_or(0) as usize;
    let chunk_size = chunk.len();
    let pkg_id = u32_at(chunk, 8).unwrap_or(0);
    let mut name_units = Vec::with_capacity(128);
    for i in 0..128 {
        let off = 12 + i * 2;
        if off + 2 > chunk.len() {
            break;
        }
        let u = u16::from_le_bytes([chunk[off], chunk[off + 1]]);
        if u == 0 {
            break;
        }
        name_units.push(u);
    }
    let pkg_name = if name_units.is_empty() {
        format!("package_{pkg_id}")
    } else {
        String::from_utf16_lossy(&name_units)
    };
    packages.push(pkg_name.clone());

    let type_strings_off = u32_at(chunk, 268).unwrap_or(0) as usize;
    let key_strings_off = u32_at(chunk, 276).unwrap_or(0) as usize;
    let type_strings = parse_pool_at(chunk, type_strings_off).unwrap_or_default();
    let key_strings = parse_pool_at(chunk, key_strings_off).unwrap_or_default();

    if header_size < 8 || header_size > chunk_size {
        return;
    }
    let mut p = header_size;
    while p + 8 <= chunk_size {
        let ctype = match u16_at(chunk, p) {
            Ok(v) => v,
            Err(_) => break,
        };
        let chdr = match u16_at(chunk, p + 2) {
            Ok(v) => v as usize,
            Err(_) => break,
        };
        let csize = match u32_at(chunk, p + 4) {
            Ok(v) => v as usize,
            Err(_) => break,
        };
        if chdr < 8 || csize < chdr || p + csize > chunk_size {
            break;
        }
        if ctype == RES_TABLE_TYPE_TYPE {
            parse_type_chunk(
                &chunk[p..p + csize],
                &pkg_name,
                &type_strings,
                &key_strings,
                global_strings,
                entries,
            );
        }
        p += csize;
    }
}

fn parse_pool_at(chunk: &[u8], offset: usize) -> Result<Vec<String>> {
    if offset == 0 || offset + 8 > chunk.len() {
        return Err(KsError::new("string pool offset out of range"));
    }
    let size = u32_at(chunk, offset + 4)? as usize;
    if offset + size > chunk.len() {
        return Err(KsError::new("string pool extends past chunk"));
    }
    parse_string_pool(&chunk[offset..offset + size])
}

fn parse_type_chunk(
    chunk: &[u8],
    pkg_name: &str,
    type_strings: &[String],
    key_strings: &[String],
    global_strings: &[String],
    entries: &mut Vec<ResourceEntry>,
) {
    if chunk.len() < 20 {
        return;
    }
    let header_size = match u16_at(chunk, 2) {
        Ok(v) => v as usize,
        Err(_) => return,
    };
    let type_id = chunk[8] as usize;
    let entry_count = match u32_at(chunk, 12) {
        Ok(v) => v as usize,
        Err(_) => return,
    };
    let entries_start = match u32_at(chunk, 16) {
        Ok(v) => v as usize,
        Err(_) => return,
    };
    let type_name = type_strings
        .get(type_id.wrapping_sub(1))
        .cloned()
        .unwrap_or_else(|| format!("type_{type_id}"));
    if header_size < 20 || header_size + entry_count.saturating_mul(4) > chunk.len() {
        return;
    }
    for i in 0..entry_count {
        let off = match u32_at(chunk, header_size + i * 4) {
            Ok(v) => v as usize,
            Err(_) => continue,
        };
        if off == NO_ENTRY as usize {
            continue;
        }
        let eoff = entries_start + off;
        if eoff + 8 > chunk.len() {
            continue;
        }
        let entry_size = match u16_at(chunk, eoff) {
            Ok(v) => v as usize,
            Err(_) => continue,
        };
        let flags = match u16_at(chunk, eoff + 2) {
            Ok(v) => v,
            Err(_) => continue,
        };
        let key_idx = match u32_at(chunk, eoff + 4) {
            Ok(v) => v,
            Err(_) => continue,
        };
        let name = key_strings
            .get(key_idx as usize)
            .cloned()
            .unwrap_or_else(|| format!("entry_{i}"));
        let is_complex = flags & 0x0001 != 0;
        let is_compact = flags & 0x0008 != 0;
        let (value_type, data, is_complex) = if is_compact {
            // Compact entry: 16-bit data in the size field, data type in the high byte of flags.
            let dtype = (flags >> 8) as u8;
            (dtype, entry_size as u32, false)
        } else if is_complex {
            let count = u32_at(chunk, eoff + 12).unwrap_or(0);
            let parent = u32_at(chunk, eoff + 8).unwrap_or(0);
            let summary = if count == 0 {
                format!("complex (parent 0x{parent:08x})")
            } else {
                format!("complex bag of {count} item(s) (parent 0x{parent:08x})")
            };
            entries.push(ResourceEntry {
                package: pkg_name.to_string(),
                type_name: type_name.clone(),
                name,
                value_type: 0,
                value: summary,
                string_index: None,
                is_complex: true,
            });
            continue;
        } else {
            let voff = eoff + entry_size.max(8);
            if voff + 8 > chunk.len() {
                continue;
            }
            (chunk[voff + 3], u32_at(chunk, voff + 4).unwrap_or(0), false)
        };
        let (value, string_index) = format_value(value_type, data, global_strings);
        entries.push(ResourceEntry {
            package: pkg_name.to_string(),
            type_name: type_name.clone(),
            name,
            value_type,
            value,
            string_index,
            is_complex,
        });
    }
}

fn format_value(value_type: u8, data: u32, global_strings: &[String]) -> (String, Option<u32>) {
    match value_type {
        TYPE_STRING => {
            let s = global_strings.get(data as usize).cloned().unwrap_or_default();
            (s, Some(data))
        }
        TYPE_REFERENCE => (
            if data == 0 {
                "@null".to_string()
            } else {
                format!("@0x{data:08x}")
            },
            None,
        ),
        TYPE_ATTRIBUTE => (format!("?0x{data:08x}"), None),
        TYPE_INT_DEC => ((data as i32).to_string(), None),
        TYPE_INT_HEX => (format!("0x{data:08x}"), None),
        TYPE_INT_BOOLEAN => ((data != 0).to_string(), None),
        TYPE_FLOAT => (f32::from_bits(data).to_string(), None),
        TYPE_DIMENSION | TYPE_FRACTION => (format!("0x{data:08x}"), None),
        0x1c..=0x1f => (format!("#{data:08x}"), None),
        TYPE_NULL => ("@empty".to_string(), None),
        _ => (format!("type 0x{value_type:02x}: 0x{data:08x}"), None),
    }
}

/// Build a patch that changes a string pool entry; exposed for tests.
pub fn patch_table_size(table: &mut [u8]) -> Result<()> {
    if table.len() < 8 {
        return Err(KsError::new("table too small"));
    }
    let mut out = Vec::new();
    put_u32(&mut out, table.len() as u32);
    table[4..8].copy_from_slice(&out);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::engines::apk::axml::write_string_pool;

    fn minimal_table() -> Vec<u8> {
        // Build a minimal ResTable with one package, one type "string", one key "app_name",
        // one entry pointing at global string 0 = "Old App".
        let global = write_string_pool(&["Old App".to_string()]).unwrap();
        let type_pool = write_string_pool(&["string".to_string()]).unwrap();
        let key_pool = write_string_pool(&["app_name".to_string()]).unwrap();

        // Type chunk
        let entries_start = 20 + 4 + 4; // header(20) + config(size field only: 4) + offsets(4)
        let entry = {
            let mut e = Vec::new();
            e.extend_from_slice(&8u16.to_le_bytes()); // entry size
            e.extend_from_slice(&0u16.to_le_bytes()); // flags
            e.extend_from_slice(&0u32.to_le_bytes()); // key index
            e.extend_from_slice(&8u16.to_le_bytes()); // Res_value size
            e.push(0);
            e.push(TYPE_STRING);
            e.extend_from_slice(&0u32.to_le_bytes()); // global string 0
            e
        };
        let type_header_size = 20 + 4; // config size 4
        let type_size = entries_start + entry.len();
        let mut type_chunk = Vec::new();
        type_chunk.extend_from_slice(&RES_TABLE_TYPE_TYPE.to_le_bytes());
        type_chunk.extend_from_slice(&(type_header_size as u16).to_le_bytes());
        type_chunk.extend_from_slice(&(type_size as u32).to_le_bytes());
        type_chunk.push(1); // id
        type_chunk.push(0); // flags
        type_chunk.extend_from_slice(&0u16.to_le_bytes());
        type_chunk.extend_from_slice(&1u32.to_le_bytes()); // entryCount
        type_chunk.extend_from_slice(&(entries_start as u32).to_le_bytes());
        type_chunk.extend_from_slice(&4u32.to_le_bytes()); // config.size
        type_chunk.extend_from_slice(&0u32.to_le_bytes()); // entry offset 0
        type_chunk.extend_from_slice(&entry);
        assert_eq!(type_chunk.len(), type_size);

        // Package chunk
        let header_size = 288usize;
        let type_strings_off = header_size as u32;
        let key_strings_off = (header_size + type_pool.len()) as u32;
        let pkg_size = header_size + type_pool.len() + key_pool.len() + type_chunk.len();
        let mut pkg = Vec::new();
        pkg.extend_from_slice(&RES_TABLE_PACKAGE_TYPE.to_le_bytes());
        pkg.extend_from_slice(&(header_size as u16).to_le_bytes());
        pkg.extend_from_slice(&(pkg_size as u32).to_le_bytes());
        pkg.extend_from_slice(&0x7fu32.to_le_bytes());
        for ch in "com.example".encode_utf16() {
            pkg.extend_from_slice(&ch.to_le_bytes());
        }
        while pkg.len() < 12 + 256 {
            pkg.extend_from_slice(&0u16.to_le_bytes());
        }
        pkg.extend_from_slice(&type_strings_off.to_le_bytes());
        pkg.extend_from_slice(&1u32.to_le_bytes());
        pkg.extend_from_slice(&key_strings_off.to_le_bytes());
        pkg.extend_from_slice(&1u32.to_le_bytes());
        pkg.extend_from_slice(&0u32.to_le_bytes()); // typeIdOffset
        assert_eq!(pkg.len(), header_size);
        pkg.extend_from_slice(&type_pool);
        pkg.extend_from_slice(&key_pool);
        pkg.extend_from_slice(&type_chunk);

        let mut table = Vec::new();
        let total = 12 + global.len() + pkg.len();
        table.extend_from_slice(&RES_TABLE_TYPE.to_le_bytes());
        table.extend_from_slice(&12u16.to_le_bytes());
        table.extend_from_slice(&(total as u32).to_le_bytes());
        table.extend_from_slice(&1u32.to_le_bytes()); // packageCount
        table.extend_from_slice(&global);
        table.extend_from_slice(&pkg);
        table
    }

    #[test]
    fn parse_and_edit_global_string() {
        let table = minimal_table();
        let mut arsc = ArscTable::parse(&table).unwrap();
        assert_eq!(arsc.global_strings, vec!["Old App".to_string()]);
        assert_eq!(arsc.entries.len(), 1);
        assert_eq!(arsc.entries[0].full_name(), "string/app_name");
        assert_eq!(arsc.entries[0].value, "Old App");
        let updated = arsc.set_global_string(0, "New Longer App Name").unwrap();
        let reparsed = ArscTable::parse(&updated).unwrap();
        assert_eq!(reparsed.entries[0].value, "New Longer App Name");
        assert_eq!(reparsed.global_strings[0], "New Longer App Name");
        assert!(arsc.set_global_string(9, "x").is_err());
    }
}
