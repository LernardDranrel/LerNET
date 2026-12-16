"""Build the offline IPtoASN directory. This tool only reads an already downloaded snapshot."""

import argparse
import datetime
import gzip
import hashlib
import ipaddress
from pathlib import Path
import struct
import unicodedata
import zlib


PAGE = 1024
MAX_INPUT = 256 * 1024 * 1024
HEADER = struct.Struct(">4sIIII32s")
DETAIL = struct.Struct(">III")
IDENTITY = struct.Struct(">IH")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def clean_label(raw):
    """Keep the supplied network description verbatim except for control characters and spacing."""
    word = raw.decode("utf-8", errors="replace")
    safe = "".join(" " if unicodedata.category(char).startswith("C") else char for char in word)
    label = " ".join(safe.split()).encode("utf-8")
    require(len(label) <= 512, "Unusually long network label")
    return label


def records(stream):
    high = {4: -1, 16: -1}
    size = 0
    for line_number, line in enumerate(iter(lambda: stream.readline(4096), b""), 1):
        size += len(line)
        require(size <= MAX_INPUT and len(line) < 4096, "Unexpected input size")
        columns = line.rstrip(b"\r\n").split(b"\t")
        require(len(columns) == 5, f"Bad row {line_number}")
        first, last, value, _, name = columns
        start = ipaddress.ip_address(first.decode("ascii")).packed
        end = ipaddress.ip_address(last.decode("ascii")).packed
        width = len(start)
        require(width == len(end) and start <= end, f"Bad interval at row {line_number}")
        require(int.from_bytes(start, "big") > high[width], f"Unsorted or overlapping row {line_number}")
        high[width] = int.from_bytes(end, "big")
        require(value.isdigit(), f"Bad AS number at row {line_number}")
        number = int(value)
        require(0 <= number <= 4_294_967_295, f"Bad AS number at row {line_number}")
        # IANA special-purpose AS numbers are not a public network identity.
        # https://www.iana.org/assignments/iana-as-numbers-special-registry/
        if number in (0, 23456) or 64496 <= number <= 65551 or number >= 4_200_000_000:
            continue
        require(number <= 2_147_483_647, f"AS number outside the supported range at row {line_number}")
        label = clean_label(name)
        yield start, end, number, b"" if label.upper() == b"AS" + value else label


def pack_page(rows):
    # A row points at a page-local (number, name) pair. Holes stay holes.
    offset = len(rows) * (2 * len(rows[0][0]) + 4)
    table, labels = bytearray(), bytearray()
    offsets = {}
    for start, end, number, label in rows:
        key = (number, label)
        if key not in offsets:
            offsets[key] = offset + len(labels)
            labels.extend(IDENTITY.pack(number, len(label)))
            labels.extend(label)
        table.extend(start + end + struct.pack(">I", offsets[key]))
    raw = table + labels
    block = zlib.compress(raw, 9)
    return rows[0][0] + DETAIL.pack(len(rows), len(raw), len(block)), block


def build(stream, stamp, digest):
    pages = {4: [], 16: []}
    pending = {4: [], 16: []}
    counts = {4: 0, 16: 0}
    for row in records(stream):
        width = len(row[0])
        pending[width].append(row)
        counts[width] += 1
        if len(pending[width]) == PAGE:
            pages[width].append(pack_page(pending[width]))
            pending[width].clear()
    for width in (4, 16):
        if pending[width]:
            pages[width].append(pack_page(pending[width]))
        require(0 < len(pages[width]) <= 4096, "Missing or unexpected address family")
    entries = pages[4] + pages[16]
    directory = b"".join(row for row, _ in entries)
    data = b"".join(block for _, block in entries)
    require(len(data) <= 32 * 1024 * 1024, "Unexpected database size")
    header = HEADER.pack(b"LNA1", stamp, len(pages[4]), len(pages[16]), len(data), digest)
    checksum = zlib.crc32(header + directory)
    return header + struct.pack(">I", checksum) + directory + data, counts


def generate(source, expected):
    require(source.stat().st_size <= 32 * 1024 * 1024, "Unexpected compressed size")
    with source.open("rb") as file:
        prefix = file.read(10)
        require(prefix.startswith(b"\x1f\x8b\x08"), "Expected the original gzipped TSV")
        date = datetime.datetime.fromtimestamp(int.from_bytes(prefix[4:8], "little"), datetime.timezone.utc)
        require(date.year >= 2020, "A dated snapshot is required")
        file.seek(0)
        digest = hashlib.sha256(file.read()).digest()
        require(digest.hex() == expected.lower(), "Source SHA-256 mismatch")
        file.seek(0)
        with gzip.GzipFile(fileobj=file) as stream:
            return build(stream, int(date.strftime("%Y%m%d")), digest)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("--sha256", required=True, help="Recorded SHA-256 of the .tsv.gz file")
    parser.add_argument("--out", type=Path, required=True, help="New .idx file. Existing files are never overwritten.")
    args = parser.parse_args()
    require(args.out.suffix == ".idx", "Expected an .idx output")
    payload, counts = generate(args.snapshot, args.sha256)
    with args.out.open("xb") as file:
        file.write(payload)
    print(f"IPv4 {counts[4]}, IPv6 {counts[16]}, {len(payload)} bytes, SHA-256 {hashlib.sha256(payload).hexdigest()}")


if __name__ == "__main__":
    main()
