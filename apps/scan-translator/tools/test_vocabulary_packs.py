"""Synthetic source-shape tests only; no AI, network, device, or actual user data."""
from pathlib import Path
import hashlib
import importlib.util
import io
import json
import tempfile
import unittest
import zipfile
from unittest.mock import patch


spec = importlib.util.spec_from_file_location("fetch_vocabulary_packs", Path(__file__).with_name("fetch-vocabulary-packs.py"))
fetcher = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fetcher)


def record(word="fixture", book="CET4_2", exams=None):
    content = {"trans": [{"pos": "n", "tranCn": "测试占位内容"}]}
    if exams is not None:
        content["exam"] = exams
    return {"headWord": word, "bookId": book, "content": {"word": {"content": content}}}


def book_archive(book_id, data):
    output = io.BytesIO()
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr(book_id + ".json", data)
    return output.getvalue()


def exam():
    # These placeholders test field mapping, not learning material.
    return {"question": "fixture-prompt", "choices": [
        {"choiceIndex": 8, "choice": "fixture-option-a"},
        {"choiceIndex": 3, "choice": "fixture-option-b"}],
        "answer": {"rightIndex": 3, "explain": "fixture-explanation"}}


class VocabularyPackTests(unittest.TestCase):
    def test_ndjson_keeps_source_meanings_without_generating_questions(self):
        data = "\n".join(json.dumps(record(word)) for word in ("fixture-a", "fixture-b")).encode()
        words = fetcher.convert_book(data, "CET4_2")
        self.assertEqual(["fixture-a", "fixture-b"], [item["word"] for item in words])
        self.assertEqual("n. 测试占位内容", words[0]["meaning"])
        self.assertEqual([], words[0]["questions"])

    def test_array_form_and_utf8_bom_are_supported(self):
        data = b"\xef\xbb\xbf" + json.dumps([record()]).encode()
        self.assertEqual(1, len(fetcher.convert_book(data, "CET4_2")))

    def test_explicit_answer_maps_choice_index_to_zero_based_position(self):
        question = fetcher.convert_exam(exam())
        self.assertEqual(1, question["answerIndex"])
        self.assertEqual("fixture-prompt", question["prompt"])
        self.assertEqual("fixture-explanation", question["explanation"])

    def test_missing_answer_is_not_inferred(self):
        value = exam()
        del value["answer"]
        with self.assertRaisesRegex(ValueError, "explicit answer"):
            fetcher.convert_exam(value)

    def test_answer_not_in_source_choices_is_rejected(self):
        value = exam()
        value["answer"]["rightIndex"] = 1
        with self.assertRaisesRegex(ValueError, "identify"):
            fetcher.convert_exam(value)

    def test_boolean_answer_is_rejected(self):
        value = exam()
        value["answer"]["rightIndex"] = True
        with self.assertRaises(ValueError):
            fetcher.convert_exam(value)

    def test_duplicate_choices_are_rejected(self):
        value = exam()
        value["choices"][1]["choice"] = value["choices"][0]["choice"]
        with self.assertRaisesRegex(ValueError, "duplicate"):
            fetcher.convert_exam(value)

    def test_source_book_mismatch_stops_conversion(self):
        with self.assertRaisesRegex(ValueError, "bookId"):
            fetcher.convert_book(json.dumps(record(book="wrong")).encode(), "CET4_2")

    def test_missing_meaning_is_not_invented(self):
        value = record()
        value["content"]["word"]["content"]["trans"] = []
        with self.assertRaisesRegex(ValueError, "translations"):
            fetcher.convert_book(json.dumps(value).encode(), "CET4_2")

    def test_merge_retains_explicit_questions_and_deduplicates_words(self):
        words = fetcher.convert_book(json.dumps([record(exams=[exam()])]).encode(), "CET4_2")
        duplicate = dict(words[0], word="FIXTURE", meaning="另一条源释义")
        result = fetcher.build_pack("fixture-pack", [words, [duplicate]])
        self.assertEqual({"title", "words"}, set(result))
        self.assertEqual(1, len(result["words"]))
        self.assertEqual(1, len(result["words"][0]["questions"]))
        self.assertEqual("n. 测试占位内容\n另一条源释义", result["words"][0]["meaning"])

    def test_duplicate_json_key_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "Duplicate JSON"):
            fetcher.read_records(b'{"headWord":"a","headWord":"b"}')

    def test_json_pack_is_utf8_and_contains_no_provenance_fields(self):
        result = fetcher.build_pack("测试词表", [[{"word": "fixture", "meaning": "占位内容", "questions": []}]])
        data = fetcher.json_bytes(result)
        self.assertIn("测试词表".encode(), data)
        self.assertEqual({"word", "meaning", "questions"}, set(json.loads(data)["words"][0]))

    def test_word_count_limit_is_enforced(self):
        with patch.object(fetcher, "MAX_WORDS", 1):
            with self.assertRaisesRegex(ValueError, "distinct words"):
                fetcher.build_pack("fixture", [[{"word": "a", "meaning": "a", "questions": []},
                                                {"word": "b", "meaning": "b", "questions": []}]])

    def test_size_limit_is_enforced(self):
        with patch.object(fetcher, "MAX_BYTES", 40):
            with self.assertRaisesRegex(ValueError, "16 MiB"):
                fetcher.build_pack("fixture", [[{"word": "a", "meaning": "a", "questions": []}]])

    def test_existing_output_is_preserved_before_network(self):
        with tempfile.TemporaryDirectory(prefix="vormor-vocabulary-tests-") as temporary:
            output = Path(temporary)
            (output / "user-notes.txt").write_text("keep", encoding="utf-8")
            with patch.object(fetcher, "read_http") as network:
                with self.assertRaisesRegex(ValueError, "without completed provenance"):
                    fetcher.fetch_packs(output)
                network.assert_not_called()
            self.assertEqual("keep", (output / "user-notes.txt").read_text(encoding="utf-8"))

    def test_existing_completed_file_is_verified_without_network(self):
        with tempfile.TemporaryDirectory(prefix="vormor-vocabulary-tests-") as temporary:
            output = Path(temporary)
            content = b"fixture"
            (output / "fixture.txt").write_bytes(content)
            manifest = {"repository": fetcher.REPOSITORY, "commit": "a" * 40,
                        "packs": [{"path": "packs/" + filename} for filename, _, _ in fetcher.PACKS],
                        "inventory": [{"path": "fixture.txt", "bytes": len(content),
                                       "sha256": hashlib.sha256(content).hexdigest()}]}
            (output / "provenance.json").write_bytes(fetcher.json_bytes(manifest))
            with patch.object(fetcher, "read_http") as network:
                self.assertEqual(manifest, fetcher.fetch_packs(output))
                network.assert_not_called()
            (output / "fixture.txt").write_bytes(b"changed")
            with self.assertRaisesRegex(ValueError, "not replaced"):
                fetcher.fetch_packs(output)
            self.assertEqual(b"changed", (output / "fixture.txt").read_bytes())

    def test_duplicate_source_paths_are_not_chosen_arbitrarily(self):
        entries = [{"type": "blob", "path": "book/111_PEPXiaoXue3_1.zip"},
                   {"type": "blob", "path": "book/222_PEPXiaoXue3_1.zip"}]
        with self.assertRaisesRegex(ValueError, "found 2"):
            fetcher.select_books({"truncated": False, "tree": entries})

    def test_incomplete_source_tree_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "incomplete"):
            fetcher.select_books({"truncated": True, "tree": []})

    def test_source_path_traversal_is_rejected(self):
        for path in ("../secret", "/absolute", "a\\b", "C:/secret", "a:stream"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                fetcher.safe_source_path(path)

    def test_redirect_cannot_downgrade_or_leave_public_github(self):
        for url in ("http://raw.githubusercontent.com/a", "https://example.com/a",
                    "https://user:pass@api.github.com/a"):
            with self.subTest(url=url), self.assertRaises(ValueError):
                fetcher.checked_url(url)

    def test_git_blob_hash_uses_github_object_framing(self):
        self.assertEqual("e69de29bb2d1d6434b8b29ae775ad8c2e48c5391", fetcher.git_blob_sha1(b""))

    def test_complete_pipeline_has_separate_provenance_and_no_replacement(self):
        commit = "b" * 40
        payloads = {}
        entries = []
        for _, _, book_ids in fetcher.PACKS:
            for book_id in book_ids:
                path = f"book/123_{book_id}.zip"
                raw = json.dumps(record(word=book_id, book=book_id, exams=[exam()])).encode()
                data = book_archive(book_id, raw)
                payloads[path] = data
                entries.append({"path": path, "type": "blob", "mode": "100644",
                                "size": len(data), "sha": fetcher.git_blob_sha1(data)})
        payloads["LICENSE"] = b"Synthetic license fixture; not an actual source license."
        entries.append({"path": "LICENSE", "type": "blob", "mode": "100644",
                        "size": len(payloads["LICENSE"]), "sha": fetcher.git_blob_sha1(payloads["LICENSE"])})

        def request(opener, url):
            if url == "https://api.github.com/repos/kajweb/dict":
                return json.dumps({"default_branch": "master", "license": {"spdx_id": "TEST-ONLY"}}).encode()
            if "/commits/" in url:
                return json.dumps({"sha": commit}).encode()
            if "/git/trees/" in url:
                return json.dumps({"truncated": False, "tree": entries}).encode()
            prefix = f"https://raw.githubusercontent.com/kajweb/dict/{commit}/"
            self.assertTrue(url.startswith(prefix))
            return payloads[url.removeprefix(prefix)]

        with tempfile.TemporaryDirectory(prefix="vormor-vocabulary-tests-") as temporary:
            output = Path(temporary)
            with patch.object(fetcher, "read_http", side_effect=request):
                manifest = fetcher.fetch_packs(output, commit)
            self.assertEqual(commit, manifest["commit"])
            self.assertEqual(6, len(manifest["packs"]))
            self.assertFalse(manifest["redistributionAllowedByThisAudit"])
            self.assertEqual(13, len(manifest["sources"]))
            self.assertEqual(8, manifest["packs"][0]["words"])
            self.assertEqual(8, manifest["packs"][0]["questions"])
            for pack in manifest["packs"]:
                self.assertEqual({"title", "words"}, set(json.loads((output / pack["path"]).read_bytes())))
            self.assertFalse(any(output.glob(".vocabulary-stage-*")))
            with patch.object(fetcher, "read_http") as network:
                self.assertEqual(manifest, fetcher.fetch_packs(output, commit))
                network.assert_not_called()

    def test_postgraduate_pack_is_selected_from_pinned_book_id(self):
        packs = fetcher.selected_packs(["postgraduate.json"])
        self.assertEqual((("postgraduate.json", "考研英语 · KaoYan_2", ("KaoYan_2",)),), packs)
        tree = {"truncated": False, "tree": [
            {"type": "blob", "path": "book/1521164654696_KaoYan_2.zip"},
            {"type": "blob", "path": "book/1521164658897_KaoYan_3.zip"}]}
        self.assertEqual({"KaoYan_2"}, set(fetcher.select_books(tree, packs)))

    def test_unknown_or_empty_selection_stops_without_network(self):
        for selected in ([], ["unknown.json"]):
            with self.subTest(selected=selected), tempfile.TemporaryDirectory() as temporary:
                with patch.object(fetcher, "read_http") as network:
                    with self.assertRaisesRegex(ValueError, "known pack"):
                        fetcher.fetch_packs(Path(temporary), pack_filenames=selected)
                    network.assert_not_called()

    def test_existing_five_pack_output_does_not_claim_to_contain_postgraduate(self):
        with tempfile.TemporaryDirectory() as temporary:
            output = Path(temporary)
            content = b"fixture"
            (output / "fixture.txt").write_bytes(content)
            manifest = {"repository": fetcher.REPOSITORY, "commit": "a" * 40,
                        "packs": [{"path": "packs/cet4.json"}],
                        "inventory": [{"path": "fixture.txt", "bytes": len(content),
                                       "sha256": hashlib.sha256(content).hexdigest()}]}
            (output / "provenance.json").write_bytes(fetcher.json_bytes(manifest))
            with patch.object(fetcher, "read_http") as network:
                with self.assertRaisesRegex(ValueError, "choose a new directory"):
                    fetcher.fetch_packs(output, pack_filenames=["postgraduate.json"])
                network.assert_not_called()
            self.assertEqual(content, (output / "fixture.txt").read_bytes())
            self.assertEqual(manifest, fetcher.parse_json((output / "provenance.json").read_bytes()))

    def test_wrong_downloaded_blob_stops_before_pack_publication(self):
        entry = {"path": "json/CET4_2.json", "type": "blob", "mode": "100644", "size": 4,
                 "sha": fetcher.git_blob_sha1(b"good")}
        with tempfile.TemporaryDirectory(prefix="vormor-vocabulary-tests-") as temporary:
            stage = Path(temporary)
            with patch.object(fetcher, "read_http", return_value=b"evil"):
                with self.assertRaisesRegex(ValueError, "pinned GitHub blob"):
                    fetcher.download_blob(None, "a" * 40, entry, stage)
            self.assertEqual([], list(stage.iterdir()))

    def test_archive_reads_only_the_selected_regular_json_member(self):
        raw = json.dumps(record()).encode()
        with tempfile.TemporaryDirectory(prefix="vormor-vocabulary-tests-") as temporary:
            stage = Path(temporary)
            data, provenance = fetcher.extract_book(book_archive("CET4_2", raw), "CET4_2", stage)
            self.assertEqual(raw, data)
            self.assertEqual(hashlib.sha256(raw).hexdigest(), provenance["memberSha256"])

    def test_archive_extra_member_is_rejected_before_writing(self):
        output = io.BytesIO()
        with zipfile.ZipFile(output, "w") as archive:
            archive.writestr("CET4_2.json", b"fixture")
            archive.writestr("../user-content", b"unsafe")
        with tempfile.TemporaryDirectory(prefix="vormor-vocabulary-tests-") as temporary:
            stage = Path(temporary)
            with self.assertRaisesRegex(ValueError, "only the selected"):
                fetcher.extract_book(output.getvalue(), "CET4_2", stage)
            self.assertEqual([], list(stage.iterdir()))

    def test_archive_symlink_member_is_rejected(self):
        output = io.BytesIO()
        member = zipfile.ZipInfo("CET4_2.json")
        member.create_system = 3
        member.external_attr = 0o120777 << 16
        with zipfile.ZipFile(output, "w") as archive:
            archive.writestr(member, "../target")
        with tempfile.TemporaryDirectory(prefix="vormor-vocabulary-tests-") as temporary:
            with self.assertRaisesRegex(ValueError, "regular file"):
                fetcher.extract_book(output.getvalue(), "CET4_2", Path(temporary))


if __name__ == "__main__":
    unittest.main()
