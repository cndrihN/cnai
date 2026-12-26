#!/usr/bin/env python3
"""Regression tests for the CN archive migration utility."""

from __future__ import annotations

import io
import tarfile
import unittest


import rename_cn


class ArchiveMigrationTests(unittest.TestCase):
    def test_pax_paths_links_and_text_payloads_are_rewritten(self) -> None:
        previous = "".join(chr(value) for value in (101, 116, 97))
        previous_title = previous.capitalize()
        previous_upper = previous.upper()
        long_file_name = "root/" + ("x" * 120) + "/" + previous_upper + "_manifest.txt"
        long_link_target = "/" + ("y" * 120) + "/" + previous + "_payload"
        payload = f"{previous_title}Namespace {previous_upper}_TOKEN {previous}Runtime".encode()

        source = io.BytesIO()
        with tarfile.open(fileobj=source, mode="w", format=tarfile.PAX_FORMAT) as archive:
            file_info = tarfile.TarInfo(long_file_name)
            file_info.size = len(payload)
            archive.addfile(file_info, io.BytesIO(payload))

            link_info = tarfile.TarInfo("root/tool-link")
            link_info.type = tarfile.SYMTYPE
            link_info.linkname = long_link_target
            archive.addfile(link_info)

        rewritten_bytes, changed = rename_cn.transform_archive(source.getvalue(), "fixture.tar")
        self.assertTrue(changed)

        with tarfile.open(fileobj=io.BytesIO(rewritten_bytes), mode="r:*") as rewritten:
            file_member, link_member = rewritten.getmembers()
            self.assertNotIn(previous, file_member.name.lower())
            self.assertIn("CN_manifest.txt", file_member.name)
            self.assertEqual(file_member.pax_headers.get("path"), file_member.name)
            rewritten_payload = rewritten.extractfile(file_member).read().decode()
            self.assertNotIn(previous, rewritten_payload.lower())

            self.assertNotIn(previous, link_member.linkname.lower())
            self.assertEqual(link_member.pax_headers.get("linkpath"), link_member.linkname)


if __name__ == "__main__":
    unittest.main()
