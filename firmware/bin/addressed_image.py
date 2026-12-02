"""Sparse, addressed firmware image helpers shared by board image builders.

The caller supplies the permitted address range and any header policy. Missing
bytes in that range are represented as erased flash (0xff), while ``present``
tracks which bytes were supplied by S-records and should be emitted again.
"""


def parse_srec(lines, base, end):
    if not 0 <= base < end:
        raise ValueError('invalid image address range')
    image = bytearray(b'\xff' * (end - base))
    present = bytearray(end - base)
    highest = 0
    for line in lines:
        line = line.strip()
        if not line or line[:2] not in ('S1', 'S2', 'S3'):
            continue
        address_bytes = {'1': 2, '2': 3, '3': 4}[line[1]]
        record = bytes.fromhex(line[2:])
        if not record or len(record) != record[0] + 1 or sum(record) & 0xff != 0xff:
            raise ValueError('invalid S-record length or checksum')
        address = int.from_bytes(record[1:1 + address_bytes], 'big')
        data = record[1 + address_bytes:-1]
        if address < base or address + len(data) > end:
            raise ValueError(f'load bytes outside image range: {address:#x}+{len(data):#x}')
        offset = address - base
        for index, byte in enumerate(data):
            at = offset + index
            if present[at] and image[at] != byte:
                raise ValueError(f'conflicting load byte at {base + at:#x}')
            image[at] = byte
            present[at] = 1
        highest = max(highest, offset + len(data))
    return image, present, highest


def chunks(image, present, length, base, size):
    at = 0
    while at < length:
        if not present[at]:
            at += 1
            continue
        last = min(at + size, length)
        while last > at and not present[last - 1]:
            last -= 1
        hole = present.find(0, at, last)
        if hole >= 0:
            last = hole
        yield base + at, image[at:last]
        at = last


def srec_line(address, data):
    body = bytes([len(data) + 5]) + address.to_bytes(4, 'big') + data
    return 'S3' + (body + bytes([~sum(body) & 0xff])).hex().upper()


def ihex_line(address, kind, data):
    body = bytes([len(data)]) + (address & 0xffff).to_bytes(2, 'big') + bytes([kind]) + data
    return ':' + (body + bytes([-sum(body) & 0xff])).hex().upper()


def emit(image, present, length, base, entry, fmt):
    """Emit only supplied bytes, preserving erased gaps and load addresses."""
    if fmt == 'srec':
        yield 'S0030000FC'
        for address, data in chunks(image, present, length, base, 32):
            yield srec_line(address, data)
        body = bytes([5]) + entry.to_bytes(4, 'big')
        yield 'S7' + (body + bytes([~sum(body) & 0xff])).hex().upper()
    elif fmt == 'hex':
        upper = None
        for address, data in chunks(image, present, length, base, 16):
            while data:
                if address >> 16 != upper:
                    upper = address >> 16
                    yield ihex_line(0, 4, upper.to_bytes(2, 'big'))
                count = min(len(data), 0x10000 - (address & 0xffff))
                yield ihex_line(address, 0, data[:count])
                address += count
                data = data[count:]
        yield ':00000001FF'
    else:
        raise ValueError(f'unsupported addressed image format: {fmt}')
