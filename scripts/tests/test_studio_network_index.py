"""Reproduce the offline network directory format with tiny, synthetic inputs."""
import gzip
import hashlib
import io
from ipaddress import ip_address
from pathlib import Path
import runpy
import struct
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile
import zlib

ROOT = Path(__file__).resolve().parents[2]
index = runpy.run_path(str(ROOT / "tools/build-hop-asn.py"))
packager = runpy.run_path(str(ROOT / "scripts/package-studio.py"))


def record(first, last, number=1234, label="Network"):
    return f"{first}\t{last}\t{number}\tZZ\t{label}\n".encode()


V4 = record("1.2.3.0", "1.2.3.255", label="  Пример\u202e   сети ")
V6 = record("2001:4860::1", "2001:4860::2", 5678, "AS5678")


class DirectoryTest(unittest.TestCase):
    def test_digest_date_directory_and_names_are_bound_to_the_same_source(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "sample.tsv.gz"
            path.write_bytes(gzip.compress(V4 + V6, mtime=1735689600))
            digest = hashlib.sha256(path.read_bytes()).digest()
            with self.assertRaisesRegex(ValueError, "SHA-256"):
                index["generate"](path, "0" * 64)
            payload, counts = index["generate"](path, digest.hex())
            self.assertEqual({4: 1, 16: 1}, counts)
            magic, date, ipv4, ipv6, size, source, crc = struct.unpack_from(">4sIIII32sI", payload)
            self.assertEqual((b"LNA1", 20250101, 1, 1, len(payload) - 100, digest),
                             (magic, date, ipv4, ipv6, size, source))
            self.assertEqual(zlib.crc32(payload[:52] + payload[56:100]), crc)
            offset = 100
            for width, table, address, number, name in ((4, 56, "1.2.3.0", 1234, "Пример сети"),
                                                        (16, 72, "2001:4860::1", 5678, "")):
                self.assertEqual(ip_address(address).packed, payload[table:table + width])
                rows, actual, packed = struct.unpack_from(">III", payload, table + width)
                page = zlib.decompress(payload[offset:offset + packed])
                self.assertEqual((1, len(page)), (rows, actual))
                pointer, = struct.unpack_from(">I", page, width * 2)
                asn, length = struct.unpack_from(">IH", page, pointer)
                self.assertEqual((number, len(name.encode()), name), (asn, length, page[pointer + 6:].decode()))
                offset += packed
            self.assertEqual(len(payload), offset)

    def test_unassigned_private_and_documentation_numbers_are_holes(self):
        for number in (0, 23456, 64496, 64511, 64512, 65534, 65535, 65536, 65551, 4200000000, 4294967294, 4294967295):
            with self.subTest(number=number):
                middle = record("2.0.0.1", "2.0.0.255", number)
                rows = list(index["records"](io.BytesIO(V4 + middle + V6)))
                self.assertEqual([1234, 5678], [item[2] for item in rows])

    def test_invalid_or_overlapping_rows_fail_instead_of_polluting_neighbouring_entries(self):
        for bad in (b"partial\n", V4, record("1.2.3.255", "2.0.0.0"), record("2.1.1.9", "2.1.1.1"),
                    record("2.1.1.1", "2001:4860::1"), record("2.0.0.1", "2.0.0.2", 4294967296),
                    record("2.0.0.1", "2.0.0.2", label="a" * 513)):
            with self.subTest(input=bad[:42]), self.assertRaises(ValueError):
                list(index["records"](io.BytesIO(V4 + bad + V6)))

    def test_a_stale_asset_is_rejected_inside_either_package(self):
        check = packager["check_network_indexes"]
        with tempfile.TemporaryDirectory() as temp, patch.dict(check.__globals__, ROOT=Path(temp)):
            folder = Path(temp) / "core-engine/src/main/assets"
            folder.mkdir(parents=True)
            for name in ("hop-geoip.idx", "hop-asn.idx"):
                (folder / name).write_bytes(name.encode())
            for prefix in ("", "assets/"):
                with self.subTest(prefix=prefix), ZipFile(io.BytesIO(), "w") as archive:
                    archive.writestr(prefix + "hop-geoip.idx", b"hop-geoip.idx")
                    archive.writestr(prefix + "hop-asn.idx", b"old")
                    with self.assertRaisesRegex(ValueError, "hop-asn"):
                        check(archive, prefix)
