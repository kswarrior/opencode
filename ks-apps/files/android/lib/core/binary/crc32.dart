import 'dart:typed_data';

/// Standard IEEE 802.3 CRC-32 (polynomial 0xEDB88320), as used by ZIP and PNG.
class Crc32 {
  static final Uint32List _table = _buildTable();

  static Uint32List _buildTable() {
    final table = Uint32List(256);
    for (var i = 0; i < 256; i++) {
      var c = i;
      for (var k = 0; k < 8; k++) {
        c = (c & 1) != 0 ? 0xEDB88320 ^ (c >> 1) : c >> 1;
      }
      table[i] = c;
    }
    return table;
  }

  int _crc = 0xFFFFFFFF;

  void add(List<int> data, [int start = 0, int? end]) {
    final stop = end ?? data.length;
    var c = _crc;
    for (var i = start; i < stop; i++) {
      c = _table[(c ^ data[i]) & 0xFF] ^ (c >> 8);
    }
    _crc = c;
  }

  int get value => _crc ^ 0xFFFFFFFF;

  static int compute(List<int> data, [int start = 0, int? end]) {
    final crc = Crc32()..add(data, start, end);
    return crc.value;
  }
}
