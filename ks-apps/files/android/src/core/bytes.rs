use crate::core::error::{KsError, Result};

/// Bounds-checked random access helpers for little-endian and big-endian data.
pub fn u8_at(data: &[u8], off: usize) -> Result<u8> {
    data.get(off).copied().ok_or_else(|| KsError::new(format!("unexpected end of data at offset 0x{off:x}")))
}

pub fn u16_at(data: &[u8], off: usize) -> Result<u16> {
    let bytes = data
        .get(off..off + 2)
        .ok_or_else(|| KsError::new(format!("unexpected end of data reading u16 at 0x{off:x}")))?;
    Ok(u16::from_le_bytes([bytes[0], bytes[1]]))
}

pub fn i16_at(data: &[u8], off: usize) -> Result<i16> {
    Ok(u16_at(data, off)? as i16)
}

pub fn u32_at(data: &[u8], off: usize) -> Result<u32> {
    let bytes = data
        .get(off..off + 4)
        .ok_or_else(|| KsError::new(format!("unexpected end of data reading u32 at 0x{off:x}")))?;
    Ok(u32::from_le_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]))
}

pub fn i32_at(data: &[u8], off: usize) -> Result<i32> {
    Ok(u32_at(data, off)? as i32)
}

pub fn u64_at(data: &[u8], off: usize) -> Result<u64> {
    let bytes = data
        .get(off..off + 8)
        .ok_or_else(|| KsError::new(format!("unexpected end of data reading u64 at 0x{off:x}")))?;
    Ok(u64::from_le_bytes([
        bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7],
    ]))
}

pub fn be_u16_at(data: &[u8], off: usize) -> Result<u16> {
    let bytes = data
        .get(off..off + 2)
        .ok_or_else(|| KsError::new(format!("unexpected end of data reading BE u16 at 0x{off:x}")))?;
    Ok(u16::from_be_bytes([bytes[0], bytes[1]]))
}

pub fn be_u32_at(data: &[u8], off: usize) -> Result<u32> {
    let bytes = data
        .get(off..off + 4)
        .ok_or_else(|| KsError::new(format!("unexpected end of data reading BE u32 at 0x{off:x}")))?;
    Ok(u32::from_be_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]))
}

pub fn slice_at(data: &[u8], off: usize, len: usize) -> Result<&[u8]> {
    let end = off
        .checked_add(len)
        .ok_or_else(|| KsError::new("offset overflow"))?;
    data.get(off..end)
        .ok_or_else(|| KsError::new(format!("unexpected end of data reading {len} bytes at 0x{off:x}")))
}

pub fn put_u16(out: &mut Vec<u8>, v: u16) {
    out.extend_from_slice(&v.to_le_bytes());
}

pub fn put_u32(out: &mut Vec<u8>, v: u32) {
    out.extend_from_slice(&v.to_le_bytes());
}

pub fn put_u64(out: &mut Vec<u8>, v: u64) {
    out.extend_from_slice(&v.to_le_bytes());
}

pub fn put_be_u32(out: &mut Vec<u8>, v: u32) {
    out.extend_from_slice(&v.to_be_bytes());
}

/// Cursor over a byte slice with checked sequential reads.
#[derive(Clone, Debug)]
pub struct Cursor<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Cursor<'a> {
    pub fn new(data: &'a [u8]) -> Self {
        Self { data, pos: 0 }
    }

    pub fn at(data: &'a [u8], pos: usize) -> Self {
        Self { data, pos }
    }

    pub fn pos(&self) -> usize {
        self.pos
    }

    pub fn len(&self) -> usize {
        self.data.len()
    }

    pub fn is_empty(&self) -> bool {
        self.data.is_empty()
    }

    pub fn remaining(&self) -> usize {
        self.data.len().saturating_sub(self.pos)
    }

    pub fn seek(&mut self, pos: usize) -> Result<()> {
        if pos > self.data.len() {
            return Err(KsError::new(format!("seek past end: 0x{pos:x} > 0x{:x}", self.data.len())));
        }
        self.pos = pos;
        Ok(())
    }

    pub fn skip(&mut self, n: usize) -> Result<()> {
        self.take(n).map(|_| ())
    }

    pub fn take(&mut self, n: usize) -> Result<&'a [u8]> {
        let slice = slice_at(self.data, self.pos, n)?;
        self.pos += n;
        Ok(slice)
    }

    pub fn u8(&mut self) -> Result<u8> {
        let v = u8_at(self.data, self.pos)?;
        self.pos += 1;
        Ok(v)
    }

    pub fn u16(&mut self) -> Result<u16> {
        let v = u16_at(self.data, self.pos)?;
        self.pos += 2;
        Ok(v)
    }

    pub fn u32(&mut self) -> Result<u32> {
        let v = u32_at(self.data, self.pos)?;
        self.pos += 4;
        Ok(v)
    }

    pub fn u64(&mut self) -> Result<u64> {
        let v = u64_at(self.data, self.pos)?;
        self.pos += 8;
        Ok(v)
    }

    pub fn uleb128(&mut self) -> Result<u32> {
        let v = read_uleb128(self.data, &mut self.pos)?;
        Ok(v)
    }

    pub fn uleb128p1(&mut self) -> Result<i32> {
        Ok(self.uleb128()? as i32 - 1)
    }

    pub fn sleb128(&mut self) -> Result<i32> {
        read_sleb128(self.data, &mut self.pos)
    }
}

pub fn read_uleb128(data: &[u8], pos: &mut usize) -> Result<u32> {
    let mut result: u32 = 0;
    let mut shift = 0;
    for _ in 0..5 {
        let b = u8_at(data, *pos)?;
        *pos += 1;
        result |= ((b & 0x7f) as u32) << shift;
        if b & 0x80 == 0 {
            return Ok(result);
        }
        shift += 7;
    }
    Err(KsError::new("malformed ULEB128 value"))
}

pub fn read_sleb128(data: &[u8], pos: &mut usize) -> Result<i32> {
    let mut result: i64 = 0;
    let mut shift = 0;
    let mut byte;
    loop {
        if shift > 35 {
            return Err(KsError::new("malformed SLEB128 value"));
        }
        byte = u8_at(data, *pos)?;
        *pos += 1;
        result |= ((byte & 0x7f) as i64) << shift;
        shift += 7;
        if byte & 0x80 == 0 {
            break;
        }
    }
    if shift < 64 && (byte & 0x40) != 0 {
        result |= !0i64 << shift;
    }
    Ok(result as i32)
}

pub fn write_uleb128(out: &mut Vec<u8>, mut value: u32) {
    loop {
        let mut byte = (value & 0x7f) as u8;
        value >>= 7;
        if value != 0 {
            byte |= 0x80;
        }
        out.push(byte);
        if value == 0 {
            break;
        }
    }
}

pub fn write_uleb128p1(out: &mut Vec<u8>, value: i32) {
    write_uleb128(out, (value + 1) as u32);
}

pub fn write_sleb128(out: &mut Vec<u8>, mut value: i32) {
    loop {
        let byte = (value & 0x7f) as u8;
        value >>= 7;
        let done = (value == 0 && byte & 0x40 == 0) || (value == -1 && byte & 0x40 != 0);
        out.push(if done { byte } else { byte | 0x80 });
        if done {
            break;
        }
    }
}

pub fn align_up(value: usize, align: usize) -> usize {
    if align <= 1 {
        return value;
    }
    (value + align - 1) & !(align - 1)
}

pub fn align_up_u64(value: u64, align: u64) -> u64 {
    if align <= 1 {
        return value;
    }
    (value + align - 1) & !(align - 1)
}

/// Decode UTF-16LE code units into a String, replacing unpaired surrogates.
pub fn utf16le_to_string(bytes: &[u8]) -> String {
    let units: Vec<u16> = bytes
        .chunks_exact(2)
        .map(|c| u16::from_le_bytes([c[0], c[1]]))
        .collect();
    String::from_utf16_lossy(&units)
}

/// Decode Modified UTF-8 as used by DEX strings.
pub fn mutf8_to_string(bytes: &[u8]) -> Result<String> {
    let mut units: Vec<u16> = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        let b = bytes[i];
        if b == 0 {
            return Err(KsError::new("MUTF-8 contains NUL byte"));
        } else if b < 0x80 {
            units.push(b as u16);
            i += 1;
        } else if b & 0xe0 == 0xc0 {
            let b2 = *bytes.get(i + 1).ok_or_else(|| KsError::new("truncated MUTF-8"))?;
            if b2 & 0xc0 != 0x80 {
                return Err(KsError::new("invalid MUTF-8 continuation"));
            }
            units.push((((b & 0x1f) as u16) << 6) | ((b2 & 0x3f) as u16));
            i += 2;
        } else if b & 0xf0 == 0xe0 {
            let b2 = *bytes.get(i + 1).ok_or_else(|| KsError::new("truncated MUTF-8"))?;
            let b3 = *bytes.get(i + 2).ok_or_else(|| KsError::new("truncated MUTF-8"))?;
            if b2 & 0xc0 != 0x80 || b3 & 0xc0 != 0x80 {
                return Err(KsError::new("invalid MUTF-8 continuation"));
            }
            units.push((((b & 0x0f) as u16) << 12) | (((b2 & 0x3f) as u16) << 6) | ((b3 & 0x3f) as u16));
            i += 3;
        } else {
            return Err(KsError::new(format!("invalid MUTF-8 lead byte 0x{b:02x}")));
        }
    }
    Ok(String::from_utf16_lossy(&units))
}

/// Encode a string as Modified UTF-8 (used for DEX string data items).
pub fn string_to_mutf8(s: &str) -> Vec<u8> {
    let mut out = Vec::with_capacity(s.len());
    for unit in s.encode_utf16() {
        match unit {
            0x0001..=0x007f => out.push(unit as u8),
            0x0080..=0x07ff => {
                out.push(0xc0 | ((unit >> 6) & 0x1f) as u8);
                out.push(0x80 | (unit & 0x3f) as u8);
            }
            _ => {
                out.push(0xe0 | ((unit >> 12) & 0x0f) as u8);
                out.push(0x80 | ((unit >> 6) & 0x3f) as u8);
                out.push(0x80 | (unit & 0x3f) as u8);
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn leb128_roundtrip() {
        for v in [0u32, 1, 127, 128, 624485, u32::MAX] {
            let mut buf = Vec::new();
            write_uleb128(&mut buf, v);
            let mut pos = 0;
            assert_eq!(read_uleb128(&buf, &mut pos).unwrap(), v);
            assert_eq!(pos, buf.len());
        }
        for v in [0i32, -1, 63, -64, 123456, -123456, i32::MIN] {
            let mut buf = Vec::new();
            write_sleb128(&mut buf, v);
            let mut pos = 0;
            assert_eq!(read_sleb128(&buf, &mut pos).unwrap(), v);
            assert_eq!(pos, buf.len());
        }
    }

    #[test]
    fn mutf8_handles_nul_and_supplementary() {
        let s = "hello\u{0000}world\u{1F600}";
        let enc = string_to_mutf8(s);
        assert!(!enc.contains(&0));
        assert_eq!(mutf8_to_string(&enc).unwrap(), s);
    }
}
