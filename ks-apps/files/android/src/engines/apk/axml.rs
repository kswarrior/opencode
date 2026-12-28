//! Android binary XML (AXML) reader, writer and manifest inspector.
//!
//! The encoder preserves the original string pool (and therefore the original
//! resource-map entries used to resolve `android:` attributes) and appends new
//! strings only when an attribute value is edited.

use std::collections::HashMap;

use crate::core::bytes::{put_u16, put_u32, u16_at, u32_at};
use crate::core::error::{KsError, Result};

pub const RES_XML_TYPE: u16 = 0x0003;
pub const RES_STRING_POOL_TYPE: u16 = 0x0001;
pub const RES_XML_RESOURCE_MAP_TYPE: u16 = 0x0180;
pub const RES_XML_START_NAMESPACE_TYPE: u16 = 0x0100;
pub const RES_XML_END_NAMESPACE_TYPE: u16 = 0x0101;
pub const RES_XML_START_ELEMENT_TYPE: u16 = 0x0102;
pub const RES_XML_END_ELEMENT_TYPE: u16 = 0x0103;
pub const RES_XML_CDATA_TYPE: u16 = 0x0104;
pub const NO_INDEX: u32 = 0xffff_ffff;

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
pub const TYPE_FIRST_COLOR: u8 = 0x1c;
pub const TYPE_LAST_COLOR: u8 = 0x1f;

pub const ANDROID_NS: &str = "http://schemas.android.com/apk/res/android";

#[derive(Clone, Debug, PartialEq)]
pub struct XmlAttr {
    pub namespace: Option<String>,
    pub name: String,
    /// Numeric resource id from the resource map for this attribute's name, if any.
    pub resource_id: Option<u32>,
    pub raw_value: Option<String>,
    pub value_type: u8,
    pub value_data: u32,
    /// Human-readable value shown in the UI.
    pub value: String,
}

impl XmlAttr {
    pub fn new(namespace: Option<&str>, name: &str, value_type: u8, value: &str) -> Self {
        Self {
            namespace: namespace.map(|s| s.to_string()),
            name: name.to_string(),
            resource_id: None,
            raw_value: Some(value.to_string()),
            value_type,
            value_data: 0,
            value: value.to_string(),
        }
    }

    pub fn is_android(&self) -> bool {
        self.namespace.as_deref() == Some(ANDROID_NS)
    }

    /// Update the attribute text while keeping its typed representation valid.
    pub fn set_text(&mut self, text: &str) -> Result<()> {
        match self.value_type {
            TYPE_STRING | TYPE_NULL => {
                self.value_type = TYPE_STRING;
                self.raw_value = Some(text.to_string());
                self.value = text.to_string();
            }
            TYPE_INT_DEC | TYPE_INT_HEX => {
                let parsed = if let Some(hex) = text.trim().strip_prefix("0x").or_else(|| text.trim().strip_prefix("0X")) {
                    i64::from_str_radix(hex, 16).map_err(|_| KsError::new(format!("'{text}' is not a valid hexadecimal integer")))?
                } else {
                    text.trim()
                        .parse::<i64>()
                        .map_err(|_| KsError::new(format!("'{text}' is not a valid integer")))?
                };
                if parsed < i32::MIN as i64 || parsed > u32::MAX as i64 {
                    return Err(KsError::new("integer is out of the 32-bit range"));
                }
                self.value_data = parsed as u32;
                self.raw_value = Some(text.to_string());
                self.value = text.to_string();
            }
            TYPE_INT_BOOLEAN => {
                let (b, canonical) = match text.trim().to_ascii_lowercase().as_str() {
                    "true" | "1" | "yes" => (true, "true"),
                    "false" | "0" | "no" => (false, "false"),
                    _ => return Err(KsError::new(format!("'{text}' is not a boolean (true/false)"))),
                };
                self.value_data = if b { 0xffff_ffff } else { 0 };
                self.raw_value = Some(canonical.to_string());
                self.value = canonical.to_string();
            }
            TYPE_REFERENCE | TYPE_ATTRIBUTE => {
                let cleaned = text.trim().trim_start_matches('@').trim_start_matches('?').trim();
                let parsed = if let Some(hex) = cleaned.strip_prefix("0x").or_else(|| cleaned.strip_prefix("0X")) {
                    u32::from_str_radix(hex, 16).map_err(|_| KsError::new(format!("'{text}' is not a valid reference")))?
                } else {
                    cleaned
                        .parse::<u32>()
                        .map_err(|_| KsError::new(format!("'{text}' is not a valid reference (use @0x7f...... or a number)")))?
                };
                self.value_data = parsed;
                self.raw_value = Some(text.to_string());
                self.value = text.to_string();
            }
            TYPE_FLOAT => {
                let f: f32 = text
                    .trim()
                    .parse()
                    .map_err(|_| KsError::new(format!("'{text}' is not a valid float")))?;
                self.value_data = f.to_bits();
                self.raw_value = Some(text.to_string());
                self.value = text.to_string();
            }
            t if (TYPE_FIRST_COLOR..=TYPE_LAST_COLOR).contains(&t) => {
                let cleaned = text.trim().trim_start_matches('#');
                let parsed = if let Some(hex) = cleaned.strip_prefix("0x").or_else(|| cleaned.strip_prefix("0X")) {
                    u32::from_str_radix(hex, 16).map_err(|_| KsError::new(format!("'{text}' is not a valid color")))?
                } else if text.trim().starts_with('#') {
                    let hex_text = match cleaned.len() {
                        6 => format!("ff{cleaned}"),
                        8 => cleaned.to_string(),
                        _ => String::new(),
                    };
                    if hex_text.is_empty() {
                        return Err(KsError::new(format!("'{text}' is not a valid color")));
                    }
                    u32::from_str_radix(&hex_text, 16)
                        .map_err(|_| KsError::new(format!("'{text}' is not a valid color")))?
                } else {
                    return Err(KsError::new(format!("'{text}' is not a valid color (use #RRGGBB or #AARRGGBB)")));
                };
                self.value_data = parsed;
                self.raw_value = Some(text.to_string());
                self.value = text.to_string();
            }
            other => {
                return Err(KsError::new(format!(
                    "editing typed attribute type 0x{other:02x} is not supported; edit the resource table instead"
                )));
            }
        }
        Ok(())
    }
}

#[derive(Clone, Debug, PartialEq)]
pub enum XmlEvent {
    StartNamespace {
        prefix: String,
        uri: String,
        line: u32,
        comment: Option<String>,
    },
    EndNamespace {
        prefix: String,
        uri: String,
        line: u32,
        comment: Option<String>,
    },
    StartElement {
        namespace: Option<String>,
        name: String,
        attrs: Vec<XmlAttr>,
        line: u32,
        comment: Option<String>,
    },
    EndElement {
        namespace: Option<String>,
        name: String,
        line: u32,
        comment: Option<String>,
    },
    CData {
        text: String,
        line: u32,
        comment: Option<String>,
    },
}

#[derive(Clone, Debug, PartialEq)]
pub struct XmlDocument {
    /// Original string pool order. Keeping it intact preserves resource-map
    /// mappings for system attributes.
    pub original_strings: Vec<String>,
    pub original_resource_ids: Vec<u32>,
    pub events: Vec<XmlEvent>,
    pub line_number: u32,
}

impl XmlDocument {
    pub fn from_events(events: Vec<XmlEvent>) -> Self {
        Self {
            original_strings: Vec::new(),
            original_resource_ids: Vec::new(),
            events,
            line_number: 0,
        }
    }

    /// Decode the binary XML at the start of `data` (the top-level chunk size
    /// determines how many bytes are consumed).
    pub fn parse(data: &[u8]) -> Result<Self> {
        if data.len() < 8 {
            return Err(KsError::new("AXML data is too small"));
        }
        let top_type = u16_at(data, 0)?;
        let header_size = u16_at(data, 2)? as usize;
        let total_size = u32_at(data, 4)? as usize;
        if top_type != RES_XML_TYPE {
            return Err(KsError::new(format!("not a binary XML document (chunk type 0x{top_type:04x})")));
        }
        if header_size < 8 || total_size < header_size || total_size > data.len() {
            return Err(KsError::new("binary XML header is out of range"));
        }
        let mut strings: Vec<String> = Vec::new();
        let mut resource_ids: Vec<u32> = Vec::new();
        let mut events: Vec<XmlEvent> = Vec::new();
        let mut offset = header_size;
        let end = total_size;

        while offset + 8 <= end {
            let chunk_type = u16_at(data, offset)?;
            let chunk_header = u16_at(data, offset + 2)? as usize;
            let chunk_size = u32_at(data, offset + 4)? as usize;
            if chunk_header < 8 || chunk_size < chunk_header || offset + chunk_size > end {
                return Err(KsError::new(format!("malformed binary XML chunk at 0x{offset:x}")));
            }
            let chunk = &data[offset..offset + chunk_size];
            match chunk_type {
                RES_STRING_POOL_TYPE => {
                    strings = parse_string_pool(chunk)?;
                }
                RES_XML_RESOURCE_MAP_TYPE => {
                    let mut p = chunk_header;
                    while p + 4 <= chunk.len() {
                        resource_ids.push(u32::from_le_bytes([chunk[p], chunk[p + 1], chunk[p + 2], chunk[p + 3]]));
                        p += 4;
                    }
                }
                RES_XML_START_NAMESPACE_TYPE | RES_XML_END_NAMESPACE_TYPE => {
                    if chunk_header < 16 || chunk.len() < chunk_header + 8 {
                        return Err(KsError::new("malformed namespace chunk"));
                    }
                    let line = u32_at(chunk, 8)?;
                    let comment = str_opt(&strings, u32_at(chunk, 12)?);
                    let prefix = str_required(&strings, u32_at(chunk, chunk_header)?, "namespace prefix")?;
                    let uri = str_required(&strings, u32_at(chunk, chunk_header + 4)?, "namespace uri")?;
                    if chunk_type == RES_XML_START_NAMESPACE_TYPE {
                        events.push(XmlEvent::StartNamespace { prefix, uri, line, comment });
                    } else {
                        events.push(XmlEvent::EndNamespace { prefix, uri, line, comment });
                    }
                }
                RES_XML_START_ELEMENT_TYPE => {
                    if chunk_header < 16 || chunk.len() < chunk_header + 20 {
                        return Err(KsError::new("malformed start element chunk"));
                    }
                    let line = u32_at(chunk, 8)?;
                    let comment = str_opt(&strings, u32_at(chunk, 12)?);
                    let ext = chunk_header;
                    let ns = str_opt(&strings, u32_at(chunk, ext)?);
                    let name = str_required(&strings, u32_at(chunk, ext + 4)?, "element name")?;
                    let attr_start = u16_at(chunk, ext + 8)? as usize;
                    let attr_size = u16_at(chunk, ext + 10)? as usize;
                    let attr_count = u16_at(chunk, ext + 12)? as usize;
                    if attr_size < 20 {
                        return Err(KsError::new("invalid attribute size in binary XML"));
                    }
                    let mut attrs = Vec::with_capacity(attr_count);
                    for i in 0..attr_count {
                        let a = ext + attr_start + i * attr_size;
                        if a + 20 > chunk.len() {
                            return Err(KsError::new("attribute extends past start element chunk"));
                        }
                        let ans = str_opt(&strings, u32_at(chunk, a)?);
                        let aname_idx = u32_at(chunk, a + 4)?;
                        let aname = str_required(&strings, aname_idx, "attribute name")?;
                        let raw_idx = u32_at(chunk, a + 8)?;
                        let data_type = chunk[a + 15];
                        let data = u32_at(chunk, a + 16)?;
                        let raw_value = str_opt(&strings, raw_idx);
                        let typed = typed_display(data_type, data, raw_value.as_deref(), &strings);
                        let value = if data_type == TYPE_STRING {
                            typed.clone()
                        } else {
                            match &raw_value {
                                Some(r) if !r.is_empty() => r.clone(),
                                _ => typed,
                            }
                        };
                        // Resource-map lookup is indexed by the attribute name's string index.
                        let resource_id = resource_ids.get(aname_idx as usize).copied().filter(|&v| v != 0);
                        attrs.push(XmlAttr {
                            namespace: ans,
                            name: aname,
                            resource_id,
                            raw_value,
                            value_type: data_type,
                            value_data: data,
                            value,
                        });
                    }
                    events.push(XmlEvent::StartElement { namespace: ns, name, attrs, line, comment });
                }
                RES_XML_END_ELEMENT_TYPE => {
                    if chunk_header < 16 || chunk.len() < chunk_header + 8 {
                        return Err(KsError::new("malformed end element chunk"));
                    }
                    let line = u32_at(chunk, 8)?;
                    let comment = str_opt(&strings, u32_at(chunk, 12)?);
                    let ns = str_opt(&strings, u32_at(chunk, chunk_header)?);
                    let name = str_required(&strings, u32_at(chunk, chunk_header + 4)?, "element name")?;
                    events.push(XmlEvent::EndElement { namespace: ns, name, line, comment });
                }
                RES_XML_CDATA_TYPE => {
                    if chunk_header < 16 || chunk.len() < chunk_header + 12 {
                        return Err(KsError::new("malformed CDATA chunk"));
                    }
                    let line = u32_at(chunk, 8)?;
                    let comment = str_opt(&strings, u32_at(chunk, 12)?);
                    let text = str_required(&strings, u32_at(chunk, chunk_header)?, "CDATA text")?;
                    events.push(XmlEvent::CData { text, line, comment });
                }
                _ => {
                    // Unknown chunk types are safely skipped.
                }
            }
            offset += chunk_size;
        }
        Ok(Self {
            original_strings: strings,
            original_resource_ids: resource_ids,
            events,
            line_number: 1,
        })
    }

    /// Encode the document back to binary XML.
    pub fn encode(&self) -> Result<Vec<u8>> {
        // Build the string pool: keep original strings (preserving resource map
        // indices), append any new strings in deterministic order.
        let mut strings = self.original_strings.clone();
        let mut resource_ids = self.original_resource_ids.clone();
        resource_ids.resize(strings.len(), 0);
        let mut lookup: HashMap<String, u32> = HashMap::new();
        // Prefer indices carrying a resource id for attribute-name lookups.
        for (i, s) in strings.iter().enumerate() {
            let entry = lookup.entry(s.clone()).or_insert(i as u32);
            if resource_ids.get(*entry as usize).copied().unwrap_or(0) == 0 && resource_ids.get(i).copied().unwrap_or(0) != 0 {
                *entry = i as u32;
            }
        }
        let mut intern = |s: &str, strings: &mut Vec<String>, resource_ids: &mut Vec<u32>| -> u32 {
            if let Some(&idx) = lookup.get(s) {
                return idx;
            }
            let idx = strings.len() as u32;
            strings.push(s.to_string());
            resource_ids.push(0);
            lookup.insert(s.to_string(), idx);
            idx
        };

        // Pre-intern attribute names and namespaces first so resource ids land
        // on stable positions.
        for ev in &self.events {
            match ev {
                XmlEvent::StartNamespace { prefix, uri, comment, .. } | XmlEvent::EndNamespace { prefix, uri, comment, .. } => {
                    intern(prefix, &mut strings, &mut resource_ids);
                    intern(uri, &mut strings, &mut resource_ids);
                    if let Some(c) = comment {
                        intern(c, &mut strings, &mut resource_ids);
                    }
                }
                XmlEvent::StartElement { namespace, name, attrs, comment, .. } => {
                    if let Some(ns) = namespace {
                        intern(ns, &mut strings, &mut resource_ids);
                    }
                    intern(name, &mut strings, &mut resource_ids);
                    if let Some(c) = comment {
                        intern(c, &mut strings, &mut resource_ids);
                    }
                    for a in attrs {
                        if let Some(ns) = &a.namespace {
                            intern(ns, &mut strings, &mut resource_ids);
                        }
                        intern(&a.name, &mut strings, &mut resource_ids);
                        if let Some(rv) = &a.raw_value {
                            intern(rv, &mut strings, &mut resource_ids);
                        }
                        if a.value_type == TYPE_STRING {
                            intern(&a.value, &mut strings, &mut resource_ids);
                        }
                    }
                }
                XmlEvent::EndElement { namespace, name, comment, .. } => {
                    if let Some(ns) = namespace {
                        intern(ns, &mut strings, &mut resource_ids);
                    }
                    intern(name, &mut strings, &mut resource_ids);
                    if let Some(c) = comment {
                        intern(c, &mut strings, &mut resource_ids);
                    }
                }
                XmlEvent::CData { text, comment, .. } => {
                    intern(text, &mut strings, &mut resource_ids);
                    if let Some(c) = comment {
                        intern(c, &mut strings, &mut resource_ids);
                    }
                }
            }
        }
        if strings.len() > u32::MAX as usize {
            return Err(KsError::new("too many strings in XML document"));
        }
        let find = |s: &str| -> u32 { lookup.get(s).copied().unwrap_or(NO_INDEX) };

        let mut body: Vec<u8> = Vec::new();
        // String pool
        let pool = write_string_pool(&strings)?;
        body.extend_from_slice(&pool);
        // Resource map (same length as string pool; zero for non-attribute names)
        if !resource_ids.is_empty() {
            let mut rm = Vec::with_capacity(8 + resource_ids.len() * 4);
            put_u16(&mut rm, RES_XML_RESOURCE_MAP_TYPE);
            put_u16(&mut rm, 8);
            put_u32(&mut rm, (8 + resource_ids.len() * 4) as u32);
            for id in &resource_ids {
                put_u32(&mut rm, *id);
            }
            body.extend_from_slice(&rm);
        }

        for ev in &self.events {
            match ev {
                XmlEvent::StartNamespace { prefix, uri, line, comment } => {
                    put_u16(&mut body, RES_XML_START_NAMESPACE_TYPE);
                    put_u16(&mut body, 16);
                    put_u32(&mut body, 24);
                    put_u32(&mut body, *line);
                    put_u32(&mut body, comment.as_deref().map(find).unwrap_or(NO_INDEX));
                    put_u32(&mut body, find(prefix));
                    put_u32(&mut body, find(uri));
                }
                XmlEvent::EndNamespace { prefix, uri, line, comment } => {
                    put_u16(&mut body, RES_XML_END_NAMESPACE_TYPE);
                    put_u16(&mut body, 16);
                    put_u32(&mut body, 24);
                    put_u32(&mut body, *line);
                    put_u32(&mut body, comment.as_deref().map(find).unwrap_or(NO_INDEX));
                    put_u32(&mut body, find(prefix));
                    put_u32(&mut body, find(uri));
                }
                XmlEvent::StartElement { namespace, name, attrs, line, comment } => {
                    let chunk_size = 16 + 20 + attrs.len() * 20;
                    put_u16(&mut body, RES_XML_START_ELEMENT_TYPE);
                    put_u16(&mut body, 16);
                    put_u32(&mut body, chunk_size as u32);
                    put_u32(&mut body, *line);
                    put_u32(&mut body, comment.as_deref().map(find).unwrap_or(NO_INDEX));
                    put_u32(&mut body, namespace.as_deref().map(find).unwrap_or(NO_INDEX));
                    put_u32(&mut body, find(name));
                    put_u16(&mut body, 20); // attributeStart
                    put_u16(&mut body, 20); // attributeSize
                    put_u16(&mut body, attrs.len() as u16);
                    put_u16(&mut body, 0); // idIndex
                    put_u16(&mut body, 0); // classIndex
                    put_u16(&mut body, 0); // styleIndex
                    for a in attrs {
                        put_u32(&mut body, a.namespace.as_deref().map(find).unwrap_or(NO_INDEX));
                        put_u32(&mut body, find(&a.name));
                        let data = if a.value_type == TYPE_STRING {
                            put_u32(&mut body, find(&a.value));
                            find(&a.value)
                        } else {
                            let raw = a.raw_value.as_deref().map(find).unwrap_or(NO_INDEX);
                            put_u32(&mut body, raw);
                            a.value_data
                        };
                        put_u16(&mut body, 8); // Res_value.size
                        body.push(0); // res0
                        body.push(a.value_type);
                        put_u32(&mut body, data);
                    }
                }
                XmlEvent::EndElement { namespace, name, line, comment } => {
                    put_u16(&mut body, RES_XML_END_ELEMENT_TYPE);
                    put_u16(&mut body, 16);
                    put_u32(&mut body, 24);
                    put_u32(&mut body, *line);
                    put_u32(&mut body, comment.as_deref().map(find).unwrap_or(NO_INDEX));
                    put_u32(&mut body, namespace.as_deref().map(find).unwrap_or(NO_INDEX));
                    put_u32(&mut body, find(name));
                }
                XmlEvent::CData { text, line, comment } => {
                    put_u16(&mut body, RES_XML_CDATA_TYPE);
                    put_u16(&mut body, 16);
                    put_u32(&mut body, 28);
                    put_u32(&mut body, *line);
                    put_u32(&mut body, comment.as_deref().map(find).unwrap_or(NO_INDEX));
                    put_u32(&mut body, find(text));
                    put_u16(&mut body, 8);
                    body.push(0);
                    body.push(TYPE_STRING);
                    put_u32(&mut body, find(text));
                }
            }
        }

        let mut out = Vec::with_capacity(8 + body.len());
        put_u16(&mut out, RES_XML_TYPE);
        put_u16(&mut out, 8);
        put_u32(&mut out, (8 + body.len()) as u32);
        out.extend_from_slice(&body);
        Ok(out)
    }

    /// Find the first start element with `name` and return a mutable reference
    /// to its matching attribute (preferring the android namespace).
    pub fn find_attr_mut(&mut self, element: &str, attr: &str) -> Option<&mut XmlAttr> {
        let mut chosen: Option<&mut XmlAttr> = None;
        for ev in &mut self.events {
            if let XmlEvent::StartElement { name, attrs, .. } = ev {
                if name == element {
                    let mut android_match: Option<&mut XmlAttr> = None;
                    let mut any_match: Option<&mut XmlAttr> = None;
                    for a in attrs.iter_mut() {
                        if a.name == attr {
                            if a.is_android() {
                                android_match = Some(a);
                                break;
                            } else if any_match.is_none() {
                                any_match = Some(a);
                            }
                        }
                    }
                    if let Some(a) = android_match.or(any_match) {
                        chosen = Some(a);
                        break;
                    }
                }
            }
        }
        chosen
    }

    pub fn find_attr(&self, element: &str, attr: &str) -> Option<&XmlAttr> {
        for ev in &self.events {
            if let XmlEvent::StartElement { name, attrs, .. } = ev {
                if name == element {
                    let mut fallback = None;
                    for a in attrs {
                        if a.name == attr {
                            if a.is_android() {
                                return Some(a);
                            }
                            if fallback.is_none() {
                                fallback = Some(a);
                            }
                        }
                    }
                    if fallback.is_some() {
                        return fallback;
                    }
                }
            }
        }
        None
    }

    pub fn set_attr(&mut self, element: &str, attr: &str, value: &str) -> Result<()> {
        let target = self
            .find_attr_mut(element, attr)
            .ok_or_else(|| KsError::new(format!("attribute '{attr}' was not found on <{element}>")))?;
        target.set_text(value)
    }

    /// Render the document as readable XML text for viewing/copying.
    pub fn render_xml(&self) -> String {
        let mut ns_map: HashMap<String, String> = HashMap::new();
        for ev in &self.events {
            if let XmlEvent::StartNamespace { prefix, uri, .. } = ev {
                ns_map.insert(uri.clone(), prefix.clone());
            }
        }
        let mut out = String::from("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        let mut depth: usize = 0;
        let mut ns_declared = false;
        let indent = |d: usize| "  ".repeat(d);
        let mut open_elements: Vec<String> = Vec::new();
        for ev in &self.events {
            match ev {
                XmlEvent::StartNamespace { .. } | XmlEvent::EndNamespace { .. } => {}
                XmlEvent::StartElement { namespace, name, attrs, .. } => {
                    let qname = qualified_name(namespace.as_deref(), name, &ns_map);
                    out.push_str(&indent(depth));
                    out.push('<');
                    out.push_str(&qname);
                    if depth == 0 && !ns_declared {
                        let mut decls: Vec<(&String, &String)> = ns_map.iter().collect();
                        decls.sort_by(|a, b| a.1.cmp(b.1));
                        for (uri, prefix) in decls {
                            out.push_str(&format!(" xmlns:{prefix}=\"{}\"", escape_xml(uri)));
                        }
                        ns_declared = true;
                    }
                    for a in attrs {
                        let aname = qualified_name(a.namespace.as_deref(), &a.name, &ns_map);
                        out.push_str(&format!(" {aname}=\"{}\"", escape_xml(&a.value)));
                    }
                    out.push_str(">\n");
                    open_elements.push(qname);
                    depth += 1;
                }
                XmlEvent::EndElement { .. } => {
                    depth = depth.saturating_sub(1);
                    if let Some(q) = open_elements.pop() {
                        out.push_str(&indent(depth));
                        out.push_str(&format!("</{q}>\n"));
                    }
                }
                XmlEvent::CData { text, .. } => {
                    out.push_str(&indent(depth));
                    out.push_str(&escape_xml(text));
                    out.push('\n');
                }
            }
        }
        out
    }
}

fn qualified_name(namespace: Option<&str>, name: &str, ns_map: &HashMap<String, String>) -> String {
    match namespace {
        Some(ns) if ns == ANDROID_NS => format!("android:{name}"),
        Some(ns) => match ns_map.get(ns) {
            Some(prefix) if !prefix.is_empty() => format!("{prefix}:{name}"),
            _ => name.to_string(),
        },
        None => name.to_string(),
    }
}

fn escape_xml(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for ch in text.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            c if c == '\n' || c == '\r' || c == '\t' || !c.is_control() => out.push(c),
            _ => out.push(' '),
        }
    }
    out
}

pub(crate) fn parse_string_pool(chunk: &[u8]) -> Result<Vec<String>> {
    if chunk.len() < 28 {
        return Err(KsError::new("string pool chunk too small"));
    }
    let header_size = u16_at(chunk, 2)? as usize;
    let size = u32_at(chunk, 4)? as usize;
    if header_size < 28 || size > chunk.len() || size < header_size {
        return Err(KsError::new("invalid string pool header"));
    }
    let string_count = u32_at(chunk, 8)? as usize;
    let style_count = u32_at(chunk, 12)? as usize;
    let flags = u32_at(chunk, 16)?;
    let strings_start = u32_at(chunk, 20)? as usize;
    let utf8 = flags & 0x100 != 0;
    if string_count > 5_000_000
        || header_size + string_count * 4 + style_count * 4 > size
        || strings_start > size
    {
        return Err(KsError::new("string pool tables are out of range"));
    }
    let mut strings = Vec::with_capacity(string_count);
    for i in 0..string_count {
        let off = u32_at(chunk, header_size + i * 4)? as usize;
        let start = strings_start
            .checked_add(off)
            .ok_or_else(|| KsError::new("string offset overflow"))?;
        if start >= size {
            return Err(KsError::new("string pool entry offset out of range"));
        }
        let s = if utf8 {
            decode_utf8_string(&chunk[start..size])?
        } else {
            decode_utf16_string(&chunk[start..size])?
        };
        strings.push(s);
    }
    Ok(strings)
}

fn decode_len8(data: &[u8], pos: &mut usize) -> Result<usize> {
    let b = *data.get(*pos).ok_or_else(|| KsError::new("truncated string length"))?;
    *pos += 1;
    if b & 0x80 != 0 {
        let b2 = *data.get(*pos).ok_or_else(|| KsError::new("truncated string length"))?;
        *pos += 1;
        Ok((((b & 0x7f) as usize) << 8) | b2 as usize)
    } else {
        Ok(b as usize)
    }
}

fn decode_utf8_string(data: &[u8]) -> Result<String> {
    let mut pos = 0;
    let _utf16_len = decode_len8(data, &mut pos)?;
    let byte_len = decode_len8(data, &mut pos)?;
    let bytes = data
        .get(pos..pos + byte_len)
        .ok_or_else(|| KsError::new("truncated UTF-8 string in string pool"))?;
    Ok(String::from_utf8_lossy(bytes).into_owned())
}

fn decode_utf16_string(data: &[u8]) -> Result<String> {
    let mut pos = 0;
    let first = u16::from_le_bytes([
        *data.get(pos).ok_or_else(|| KsError::new("truncated UTF-16 length"))?,
        *data.get(pos + 1).ok_or_else(|| KsError::new("truncated UTF-16 length"))?,
    ]);
    pos += 2;
    let len = if first & 0x8000 != 0 {
        let second = u16::from_le_bytes([
            *data.get(pos).ok_or_else(|| KsError::new("truncated UTF-16 length"))?,
            *data.get(pos + 1).ok_or_else(|| KsError::new("truncated UTF-16 length"))?,
        ]);
        pos += 2;
        (((first & 0x7fff) as usize) << 16) | second as usize
    } else {
        first as usize
    };
    let byte_len = len
        .checked_mul(2)
        .ok_or_else(|| KsError::new("UTF-16 string length overflow"))?;
    let bytes = data
        .get(pos..pos + byte_len)
        .ok_or_else(|| KsError::new("truncated UTF-16 string in string pool"))?;
    let units: Vec<u16> = bytes.chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect();
    Ok(String::from_utf16_lossy(&units))
}

fn encode_len8(out: &mut Vec<u8>, len: usize) {
    if len < 0x80 {
        out.push(len as u8);
    } else {
        out.push(0x80 | ((len >> 8) & 0x7f) as u8);
        out.push((len & 0xff) as u8);
    }
}

pub(crate) fn write_string_pool(strings: &[String]) -> Result<Vec<u8>> {
    if strings.len() > u32::MAX as usize {
        return Err(KsError::new("string pool too large"));
    }
    let header_size = 28usize;
    let strings_start = header_size + strings.len() * 4;
    let mut data = Vec::new();
    let mut offsets = Vec::with_capacity(strings.len());
    for s in strings {
        offsets.push(u32::try_from(data.len()).map_err(|_| KsError::new("string pool exceeds 4 GiB"))?);
        let utf16_len = s.encode_utf16().count();
        let bytes = s.as_bytes();
        encode_len8(&mut data, utf16_len);
        encode_len8(&mut data, bytes.len());
        data.extend_from_slice(bytes);
        data.push(0);
    }
    while data.len() % 4 != 0 {
        data.push(0);
    }
    let size = strings_start + data.len();
    let mut out = Vec::with_capacity(size);
    put_u16(&mut out, RES_STRING_POOL_TYPE);
    put_u16(&mut out, header_size as u16);
    put_u32(&mut out, size as u32);
    put_u32(&mut out, strings.len() as u32);
    put_u32(&mut out, 0); // styleCount
    put_u32(&mut out, 0x100); // UTF8_FLAG
    put_u32(&mut out, strings_start as u32);
    put_u32(&mut out, 0); // stylesStart
    for off in offsets {
        put_u32(&mut out, off);
    }
    out.extend_from_slice(&data);
    Ok(out)
}

fn str_opt(strings: &[String], idx: u32) -> Option<String> {
    if idx == NO_INDEX {
        None
    } else {
        strings.get(idx as usize).cloned()
    }
}

fn str_required(strings: &[String], idx: u32, what: &str) -> Result<String> {
    if idx == NO_INDEX {
        return Ok(String::new());
    }
    strings
        .get(idx as usize)
        .cloned()
        .ok_or_else(|| KsError::new(format!("{what} string index {idx} is out of range")))
}

pub fn typed_display(data_type: u8, data: u32, raw: Option<&str>, strings: &[String]) -> String {
    match data_type {
        TYPE_STRING => strings.get(data as usize).cloned().unwrap_or_default(),
        TYPE_INT_DEC => (data as i32).to_string(),
        TYPE_INT_HEX => format!("0x{data:08x}"),
        TYPE_INT_BOOLEAN => {
            if data != 0 {
                "true".to_string()
            } else {
                "false".to_string()
            }
        }
        TYPE_REFERENCE => format!("@0x{data:08x}"),
        TYPE_ATTRIBUTE => format!("?0x{data:08x}"),
        TYPE_FLOAT => f32::from_bits(data).to_string(),
        TYPE_DIMENSION | TYPE_FRACTION => raw.unwrap_or("").to_string(),
        t if (TYPE_FIRST_COLOR..=TYPE_LAST_COLOR).contains(&t) => format!("#{data:08x}"),
        _ => raw.unwrap_or("").to_string(),
    }
}

/// High-level manifest facts used by the APK overview and manifest editor.
#[derive(Clone, Debug, Default)]
pub struct ComponentInfo {
    pub kind: String,
    pub name: String,
    pub exported: Option<bool>,
}

#[derive(Clone, Debug, Default)]
pub struct ManifestInfo {
    pub package: Option<String>,
    pub split: Option<String>,
    pub version_code: Option<String>,
    pub version_name: Option<String>,
    pub min_sdk: Option<String>,
    pub target_sdk: Option<String>,
    pub max_sdk: Option<String>,
    pub app_label: Option<String>,
    pub app_name: Option<String>,
    pub debuggable: Option<bool>,
    pub permissions: Vec<String>,
    pub declared_permissions: Vec<String>,
    pub features: Vec<String>,
    pub components: Vec<ComponentInfo>,
    pub activities: Vec<String>,
    pub services: Vec<String>,
    pub receivers: Vec<String>,
    pub providers: Vec<String>,
    pub uses_cleartext: Option<bool>,
}

fn bool_from_attr(a: &XmlAttr) -> Option<bool> {
    match a.value_type {
        TYPE_INT_BOOLEAN => Some(a.value_data != 0),
        TYPE_INT_DEC | TYPE_INT_HEX => Some(a.value_data != 0),
        _ => match a.value.as_str() {
            "true" => Some(true),
            "false" => Some(false),
            _ => None,
        },
    }
}

impl ManifestInfo {
    pub fn from_document(doc: &XmlDocument) -> Self {
        let mut info = ManifestInfo::default();
        let mut stack: Vec<String> = Vec::new();
        let attr = |attrs: &[XmlAttr], name: &str, android_only: bool| -> Option<XmlAttr> {
            let mut fallback = None;
            for a in attrs {
                if a.name == name {
                    if a.is_android() {
                        return Some(a.clone());
                    }
                    if !android_only && fallback.is_none() {
                        fallback = Some(a.clone());
                    }
                }
            }
            fallback
        };
        for ev in &doc.events {
            match ev {
                XmlEvent::StartElement { name, attrs, .. } => {
                    let parent = stack.last().map(|s| s.as_str()).unwrap_or("");
                    match name.as_str() {
                        "manifest" => {
                            info.package = attr(attrs, "package", false).map(|a| a.value);
                            info.split = attr(attrs, "split", false).map(|a| a.value);
                            info.version_code = attr(attrs, "versionCode", false).map(|a| a.value);
                            info.version_name = attr(attrs, "versionName", false).map(|a| a.value);
                        }
                        "uses-sdk" => {
                            if let Some(a) = attr(attrs, "minSdkVersion", false) {
                                info.min_sdk = Some(a.value);
                            }
                            if let Some(a) = attr(attrs, "targetSdkVersion", false) {
                                info.target_sdk = Some(a.value);
                            }
                            if let Some(a) = attr(attrs, "maxSdkVersion", false) {
                                info.max_sdk = Some(a.value);
                            }
                        }
                        "uses-permission" | "uses-permission-sdk-23" => {
                            if let Some(a) = attr(attrs, "name", true) {
                                info.permissions.push(a.value);
                            }
                        }
                        "permission" => {
                            if let Some(a) = attr(attrs, "name", true) {
                                info.declared_permissions.push(a.value);
                            }
                        }
                        "uses-feature" => {
                            if let Some(a) = attr(attrs, "name", true) {
                                info.features.push(a.value);
                            }
                        }
                        "application" if parent == "manifest" => {
                            info.app_label = attr(attrs, "label", true).map(|a| a.value);
                            info.app_name = attr(attrs, "name", true).map(|a| a.value);
                            info.debuggable = attr(attrs, "debuggable", true).and_then(|a| bool_from_attr(&a));
                            info.uses_cleartext = attr(attrs, "usesCleartextTraffic", true).and_then(|a| bool_from_attr(&a));
                        }
                        "activity" | "activity-alias" | "service" | "receiver" | "provider" => {
                            if let Some(a) = attr(attrs, "name", true) {
                                info.components.push(ComponentInfo {
                                    kind: name.clone(),
                                    name: a.value.clone(),
                                    exported: attr(attrs, "exported", true).and_then(|e| bool_from_attr(&e)),
                                });
                                match name.as_str() {
                                    "activity" | "activity-alias" => info.activities.push(a.value),
                                    "service" => info.services.push(a.value),
                                    "receiver" => info.receivers.push(a.value),
                                    "provider" => info.providers.push(a.value),
                                    _ => {}
                                }
                            }
                        }
                        _ => {}
                    }
                    stack.push(name.clone());
                }
                XmlEvent::EndElement { name, .. } => {
                    if stack.last().map(|s| s.as_str()) == Some(name.as_str()) {
                        stack.pop();
                    }
                }
                _ => {}
            }
        }
        info
    }
}

/// Attributes exposed in the manifest editor UI: (element, attribute, label, kind hint).
pub fn editable_manifest_attrs() -> Vec<(&'static str, &'static str, &'static str)> {
    vec![
        ("manifest", "package", "Package name"),
        ("manifest", "versionCode", "Version code"),
        ("manifest", "versionName", "Version name"),
        ("uses-sdk", "minSdkVersion", "Min SDK"),
        ("uses-sdk", "targetSdkVersion", "Target SDK"),
        ("application", "label", "Application label"),
        ("application", "debuggable", "Debuggable"),
        ("application", "usesCleartextTraffic", "Uses cleartext traffic"),
    ]
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_doc() -> XmlDocument {
        XmlDocument::from_events(vec![
            XmlEvent::StartNamespace {
                prefix: "android".into(),
                uri: ANDROID_NS.into(),
                line: 2,
                comment: None,
            },
            XmlEvent::StartElement {
                namespace: None,
                name: "manifest".into(),
                line: 2,
                comment: None,
                attrs: vec![
                    XmlAttr::new(None, "package", TYPE_STRING, "com.example.app"),
                    XmlAttr::new(Some(ANDROID_NS), "versionCode", TYPE_INT_DEC, "7"),
                    XmlAttr::new(Some(ANDROID_NS), "versionName", TYPE_STRING, "1.2.3"),
                ],
            },
            XmlEvent::StartElement {
                namespace: None,
                name: "uses-sdk".into(),
                line: 3,
                comment: None,
                attrs: vec![
                    XmlAttr::new(Some(ANDROID_NS), "minSdkVersion", TYPE_INT_DEC, "21"),
                    XmlAttr::new(Some(ANDROID_NS), "targetSdkVersion", TYPE_INT_DEC, "34"),
                ],
            },
            XmlEvent::EndElement {
                namespace: None,
                name: "uses-sdk".into(),
                line: 3,
                comment: None,
            },
            XmlEvent::StartElement {
                namespace: None,
                name: "application".into(),
                line: 4,
                comment: None,
                attrs: vec![
                    XmlAttr::new(Some(ANDROID_NS), "label", TYPE_STRING, "@string/app_name"),
                    XmlAttr::new(Some(ANDROID_NS), "debuggable", TYPE_INT_BOOLEAN, "false"),
                ],
            },
            XmlEvent::EndElement {
                namespace: None,
                name: "application".into(),
                line: 4,
                comment: None,
            },
            XmlEvent::EndElement {
                namespace: None,
                name: "manifest".into(),
                line: 2,
                comment: None,
            },
            XmlEvent::EndNamespace {
                prefix: "android".into(),
                uri: ANDROID_NS.into(),
                line: 2,
                comment: None,
            },
        ])
    }

    #[test]
    fn roundtrip_preserves_manifest_facts() {
        let doc = sample_doc();
        let encoded = doc.encode().unwrap();
        let parsed = XmlDocument::parse(&encoded).unwrap();
        let info = ManifestInfo::from_document(&parsed);
        assert_eq!(info.package.as_deref(), Some("com.example.app"));
        assert_eq!(info.version_code.as_deref(), Some("7"));
        assert_eq!(info.version_name.as_deref(), Some("1.2.3"));
        assert_eq!(info.min_sdk.as_deref(), Some("21"));
        assert_eq!(info.target_sdk.as_deref(), Some("34"));
        assert_eq!(info.app_label.as_deref(), Some("@string/app_name"));
        assert_eq!(info.debuggable, Some(false));
    }

    #[test]
    fn edits_typed_attributes() {
        let doc = sample_doc();
        let encoded = doc.encode().unwrap();
        let mut parsed = XmlDocument::parse(&encoded).unwrap();
        parsed.set_attr("manifest", "versionName", "2.0.0").unwrap();
        parsed.set_attr("manifest", "versionCode", "42").unwrap();
        parsed.set_attr("uses-sdk", "minSdkVersion", "24").unwrap();
        parsed.set_attr("application", "debuggable", "true").unwrap();
        let re = parsed.encode().unwrap();
        let info = ManifestInfo::from_document(&XmlDocument::parse(&re).unwrap());
        assert_eq!(info.version_name.as_deref(), Some("2.0.0"));
        assert_eq!(info.version_code.as_deref(), Some("42"));
        assert_eq!(info.min_sdk.as_deref(), Some("24"));
        assert_eq!(info.debuggable, Some(true));
        assert!(parsed.set_attr("manifest", "versionCode", "abc").is_err());
        assert!(parsed.set_attr("manifest", "missing", "x").is_err());
        let rendered = parsed.render_xml();
        assert!(rendered.contains("package=\"com.example.app\""));
        assert!(rendered.contains("android:versionCode=\"42\""));
    }
}
