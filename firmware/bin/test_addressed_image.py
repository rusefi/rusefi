"""Tests for the shared sparse image encoding, independent of any board header."""

import unittest

from addressed_image import emit, parse_srec, srec_line


class AddressedImageTest(unittest.TestCase):
    def test_sparse_srec_round_trip_at_arbitrary_base(self):
        base = 0x120000
        records = [srec_line(base, b'\x01\x02'), srec_line(base + 0x20, b'\x80\xff')]
        image, present, length = parse_srec(records, base, base + 0x100)
        self.assertEqual(length, 0x22)
        self.assertEqual(image[2:0x20], b'\xff' * 0x1e)
        self.assertFalse(any(present[2:0x20]))
        output = list(emit(image, present, length, base, base + 0x20, 'srec'))
        replay, replay_present, replay_length = parse_srec(output, base, base + 0x100)
        self.assertEqual((replay, replay_present, replay_length), (image, present, length))
        self.assertTrue(output[-1].startswith('S7'))

    def test_rejects_conflicting_overlap_and_bad_checksum(self):
        base = 0x20000
        with self.assertRaisesRegex(ValueError, 'conflicting'):
            parse_srec([srec_line(base, b'\x01'), srec_line(base, b'\x02')], base, base + 0x100)
        bad = srec_line(base, b'\x01')[:-2] + '00'
        with self.assertRaisesRegex(ValueError, 'checksum'):
            parse_srec([bad], base, base + 0x100)
        with self.assertRaisesRegex(ValueError, 'length'):
            parse_srec(['S3'], base, base + 0x100)
        with self.assertRaisesRegex(ValueError, 'outside image range'):
            parse_srec([srec_line(base - 1, b'\x01')], base, base + 0x100)

    def test_hex_records_cross_upper_address_boundary(self):
        base = 0x1fff0
        image = bytearray(range(32))
        present = bytearray(b'\x01' * 32)
        lines = list(emit(image, present, 32, base, base, 'hex'))
        self.assertEqual(lines[0], ':020000040001F9')
        self.assertIn(':020000040002F8', lines)
        self.assertEqual(lines[-1], ':00000001FF')
        for line in lines:
            record = bytes.fromhex(line[1:])
            self.assertEqual(sum(record) & 0xff, 0)


if __name__ == '__main__':
    unittest.main()
