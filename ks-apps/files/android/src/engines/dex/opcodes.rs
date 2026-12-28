//! Dalvik opcode table (all 256 slots) and instruction formats.
//! Adapted from Craft Anything's `craft-anything-formats` dex opcode table
//! (Apache-2.0 OR MIT); see THIRD_PARTY_NOTICES.md.

/// What an index operand refers to.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum IndexKind {
    None,
    String,
    Type,
    Field,
    Method,
    CallSite,
    MethodHandle,
    Proto,
}

/// Instruction formats from the Dalvik specification (`10x`, `35c`, …).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Fmt {
    F10x,
    F12x,
    F11n,
    F11x,
    F10t,
    F20t,
    F22x,
    F21t,
    F21s,
    F21h,
    F21c,
    F23x,
    F22b,
    F22t,
    F22s,
    F22c,
    F30t,
    F32x,
    F31i,
    F31t,
    F31c,
    F35c,
    F3rc,
    F45cc,
    F4rcc,
    F51l,
}

impl Fmt {
    /// Length in 16-bit code units.
    pub fn units(self) -> usize {
        use Fmt::*;
        match self {
            F10x | F12x | F11n | F11x | F10t => 1,
            F20t | F22x | F21t | F21s | F21h | F21c | F23x | F22b | F22t | F22s | F22c => 2,
            F30t | F32x | F31i | F31t | F31c | F35c | F3rc => 3,
            F45cc | F4rcc => 4,
            F51l => 5,
        }
    }
}

/// One opcode slot.
#[derive(Debug, Clone, Copy)]
pub struct Op {
    pub name: &'static str,
    pub fmt: Fmt,
    pub index: IndexKind,
}

const fn op(name: &'static str, fmt: Fmt, index: IndexKind) -> Op {
    Op { name, fmt, index }
}

const UNUSED: Op = op("unused", Fmt::F10x, IndexKind::None);

const UNOPS: [&str; 21] = [
    "neg-int",
    "not-int",
    "neg-long",
    "not-long",
    "neg-float",
    "neg-double",
    "int-to-long",
    "int-to-float",
    "int-to-double",
    "long-to-int",
    "long-to-float",
    "long-to-double",
    "float-to-int",
    "float-to-long",
    "float-to-double",
    "double-to-int",
    "double-to-long",
    "double-to-float",
    "int-to-byte",
    "int-to-char",
    "int-to-short",
];

const BINOPS: [&str; 32] = [
    "add-int",
    "sub-int",
    "mul-int",
    "div-int",
    "rem-int",
    "and-int",
    "or-int",
    "xor-int",
    "shl-int",
    "shr-int",
    "ushr-int",
    "add-long",
    "sub-long",
    "mul-long",
    "div-long",
    "rem-long",
    "and-long",
    "or-long",
    "xor-long",
    "shl-long",
    "shr-long",
    "ushr-long",
    "add-float",
    "sub-float",
    "mul-float",
    "div-float",
    "rem-float",
    "add-double",
    "sub-double",
    "mul-double",
    "div-double",
    "rem-double",
];

const BINOPS_2ADDR: [&str; 32] = [
    "add-int/2addr",
    "sub-int/2addr",
    "mul-int/2addr",
    "div-int/2addr",
    "rem-int/2addr",
    "and-int/2addr",
    "or-int/2addr",
    "xor-int/2addr",
    "shl-int/2addr",
    "shr-int/2addr",
    "ushr-int/2addr",
    "add-long/2addr",
    "sub-long/2addr",
    "mul-long/2addr",
    "div-long/2addr",
    "rem-long/2addr",
    "and-long/2addr",
    "or-long/2addr",
    "xor-long/2addr",
    "shl-long/2addr",
    "shr-long/2addr",
    "ushr-long/2addr",
    "add-float/2addr",
    "sub-float/2addr",
    "mul-float/2addr",
    "div-float/2addr",
    "rem-float/2addr",
    "add-double/2addr",
    "sub-double/2addr",
    "mul-double/2addr",
    "div-double/2addr",
    "rem-double/2addr",
];

const LIT16: [&str; 8] = ["add-int/lit16", "rsub-int", "mul-int/lit16", "div-int/lit16", "rem-int/lit16", "and-int/lit16", "or-int/lit16", "xor-int/lit16"];
const LIT8: [&str; 11] = [
    "add-int/lit8",
    "rsub-int/lit8",
    "mul-int/lit8",
    "div-int/lit8",
    "rem-int/lit8",
    "and-int/lit8",
    "or-int/lit8",
    "xor-int/lit8",
    "shl-int/lit8",
    "shr-int/lit8",
    "ushr-int/lit8",
];
const CMP: [&str; 5] = ["cmpl-float", "cmpg-float", "cmpl-double", "cmpg-double", "cmp-long"];
const IF2: [&str; 6] = ["if-eq", "if-ne", "if-lt", "if-ge", "if-gt", "if-le"];
const IFZ: [&str; 6] = ["if-eqz", "if-nez", "if-ltz", "if-gez", "if-gtz", "if-lez"];
const ARR: [&str; 14] = [
    "aget",
    "aget-wide",
    "aget-object",
    "aget-boolean",
    "aget-byte",
    "aget-char",
    "aget-short",
    "aput",
    "aput-wide",
    "aput-object",
    "aput-boolean",
    "aput-byte",
    "aput-char",
    "aput-short",
];
const IFIELD: [&str; 14] = [
    "iget",
    "iget-wide",
    "iget-object",
    "iget-boolean",
    "iget-byte",
    "iget-char",
    "iget-short",
    "iput",
    "iput-wide",
    "iput-object",
    "iput-boolean",
    "iput-byte",
    "iput-char",
    "iput-short",
];
const SFIELD: [&str; 14] = [
    "sget",
    "sget-wide",
    "sget-object",
    "sget-boolean",
    "sget-byte",
    "sget-char",
    "sget-short",
    "sput",
    "sput-wide",
    "sput-object",
    "sput-boolean",
    "sput-byte",
    "sput-char",
    "sput-short",
];
const INVOKE: [&str; 5] = ["invoke-virtual", "invoke-super", "invoke-direct", "invoke-static", "invoke-interface"];
const INVOKE_RANGE: [&str; 5] = ["invoke-virtual/range", "invoke-super/range", "invoke-direct/range", "invoke-static/range", "invoke-interface/range"];

fn pick(list: &[&'static str], i: u8, base: u8) -> &'static str {
    list.get(usize::from(i.wrapping_sub(base))).copied().unwrap_or("unused")
}

/// The opcode table entry for `b`.
pub fn opcode(b: u8) -> Op {
    use Fmt::*;
    use IndexKind as K;
    match b {
        0x00 => op("nop", F10x, K::None),
        0x01 => op("move", F12x, K::None),
        0x02 => op("move/from16", F22x, K::None),
        0x03 => op("move/16", F32x, K::None),
        0x04 => op("move-wide", F12x, K::None),
        0x05 => op("move-wide/from16", F22x, K::None),
        0x06 => op("move-wide/16", F32x, K::None),
        0x07 => op("move-object", F12x, K::None),
        0x08 => op("move-object/from16", F22x, K::None),
        0x09 => op("move-object/16", F32x, K::None),
        0x0a => op("move-result", F11x, K::None),
        0x0b => op("move-result-wide", F11x, K::None),
        0x0c => op("move-result-object", F11x, K::None),
        0x0d => op("move-exception", F11x, K::None),
        0x0e => op("return-void", F10x, K::None),
        0x0f => op("return", F11x, K::None),
        0x10 => op("return-wide", F11x, K::None),
        0x11 => op("return-object", F11x, K::None),
        0x12 => op("const/4", F11n, K::None),
        0x13 => op("const/16", F21s, K::None),
        0x14 => op("const", F31i, K::None),
        0x15 => op("const/high16", F21h, K::None),
        0x16 => op("const-wide/16", F21s, K::None),
        0x17 => op("const-wide/32", F31i, K::None),
        0x18 => op("const-wide", F51l, K::None),
        0x19 => op("const-wide/high16", F21h, K::None),
        0x1a => op("const-string", F21c, K::String),
        0x1b => op("const-string/jumbo", F31c, K::String),
        0x1c => op("const-class", F21c, K::Type),
        0x1d => op("monitor-enter", F11x, K::None),
        0x1e => op("monitor-exit", F11x, K::None),
        0x1f => op("check-cast", F21c, K::Type),
        0x20 => op("instance-of", F22c, K::Type),
        0x21 => op("array-length", F12x, K::None),
        0x22 => op("new-instance", F21c, K::Type),
        0x23 => op("new-array", F22c, K::Type),
        0x24 => op("filled-new-array", F35c, K::Type),
        0x25 => op("filled-new-array/range", F3rc, K::Type),
        0x26 => op("fill-array-data", F31t, K::None),
        0x27 => op("throw", F11x, K::None),
        0x28 => op("goto", F10t, K::None),
        0x29 => op("goto/16", F20t, K::None),
        0x2a => op("goto/32", F30t, K::None),
        0x2b => op("packed-switch", F31t, K::None),
        0x2c => op("sparse-switch", F31t, K::None),
        0x2d..=0x31 => op(pick(&CMP, b, 0x2d), F23x, K::None),
        0x32..=0x37 => op(pick(&IF2, b, 0x32), F22t, K::None),
        0x38..=0x3d => op(pick(&IFZ, b, 0x38), F21t, K::None),
        0x44..=0x51 => op(pick(&ARR, b, 0x44), F23x, K::None),
        0x52..=0x5f => op(pick(&IFIELD, b, 0x52), F22c, K::Field),
        0x60..=0x6d => op(pick(&SFIELD, b, 0x60), F21c, K::Field),
        0x6e..=0x72 => op(pick(&INVOKE, b, 0x6e), F35c, K::Method),
        0x74..=0x78 => op(pick(&INVOKE_RANGE, b, 0x74), F3rc, K::Method),
        0x7b..=0x8f => op(pick(&UNOPS, b, 0x7b), F12x, K::None),
        0x90..=0xaf => op(pick(&BINOPS, b, 0x90), F23x, K::None),
        0xb0..=0xcf => op(pick(&BINOPS_2ADDR, b, 0xb0), F12x, K::None),
        0xd0..=0xd7 => op(pick(&LIT16, b, 0xd0), F22s, K::None),
        0xd8..=0xe2 => op(pick(&LIT8, b, 0xd8), F22b, K::None),
        0xfa => op("invoke-polymorphic", F45cc, K::Method),
        0xfb => op("invoke-polymorphic/range", F4rcc, K::Method),
        0xfc => op("invoke-custom", F35c, K::CallSite),
        0xfd => op("invoke-custom/range", F3rc, K::CallSite),
        0xfe => op("const-method-handle", F21c, K::MethodHandle),
        0xff => op("const-method-type", F21c, K::Proto),
        _ => UNUSED,
    }
}

