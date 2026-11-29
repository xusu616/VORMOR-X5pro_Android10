"""Download selected kajweb/dict source files and build private vocabulary packs.

Python 3.12+ standard library only. Uses public HTTPS GET, never ADB or an AI API.
Existing files are never replaced. Provenance is separate from the import JSON.
"""
from pathlib import Path, PurePosixPath
import argparse
import datetime
import hashlib
import io
import json
import os
import re
import sys
import urllib.parse
import urllib.request
import uuid
import zipfile


REPOSITORY = "kajweb/dict"
PINNED_COMMIT = "3992bcb94c800a2fd38a9fd6ff95b2353e755363"
MAX_BYTES = 16 * 1024 * 1024
MAX_WORDS = 50_000
MAX_QUESTIONS = 200_000
PACKS = (
    ("elementary-pep.json", "小学 PEP 三至六年级汇总", tuple(
        f"PEPXiaoXue{grade}_{term}" for grade in range(3, 7) for term in (1, 2))),
    ("junior-high.json", "初中 · ChuZhong_2", ("ChuZhong_2",)),
    ("senior-high.json", "高中 · GaoZhong_2", ("GaoZhong_2",)),
    ("cet4.json", "大学英语四级 · CET4_2", ("CET4_2",)),
    ("cet6.json", "大学英语六级 · CET6_2", ("CET6_2",)),
    ("postgraduate.json", "考研英语 · KaoYan_2", ("KaoYan_2",)),
)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def git_blob_sha1(data):
    return hashlib.sha1(b"blob " + str(len(data)).encode("ascii") + b"\0" + data).hexdigest()


def is_link(path):
    return path.is_symlink() or path.is_junction()


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"Duplicate JSON key: {key}")
        result[key] = value
    return result


def parse_json(data):
    return json.loads(data.decode("utf-8-sig"), object_pairs_hook=unique_object)


def json_bytes(value):
    return (json.dumps(value, ensure_ascii=False, indent=2, allow_nan=False) + "\n").encode("utf-8")


def checked_text(value, field, limit, allow_empty=False):
    if not isinstance(value, str) or len(value.encode("utf-16-le")) // 2 > limit or "\0" in value:
        raise ValueError(f"Invalid {field}: expected text within {limit} UTF-16 characters")
    clean = value.strip()
    if not clean and not allow_empty:
        raise ValueError(f"Empty {field}")
    return clean


def convert_exam(exam):
    """Keep only the source's explicit prompt, options, answer and explanation.

    rightIndex refers to choiceIndex, which need not equal the array position.
    Examples, synonyms and translations are never converted into questions.
    """
    if not isinstance(exam, dict) or not isinstance(exam.get("answer"), dict):
        raise ValueError("Source exam must contain an explicit answer object")
    prompt = checked_text(exam.get("question"), "exam prompt", 4096)
    options = exam.get("choices")
    if not isinstance(options, list) or not 2 <= len(options) <= 8:
        raise ValueError("Source exam must contain 2 to 8 explicit choices")
    choices = []
    source_indices = []
    for option in options:
        if not isinstance(option, dict) or type(option.get("choiceIndex")) is not int:
            raise ValueError("Every source choice needs an integer choiceIndex")
        source_indices.append(option["choiceIndex"])
        choices.append(checked_text(option.get("choice"), "exam choice", 2048))
    if len(set(source_indices)) != len(source_indices) or len(set(choices)) != len(choices):
        raise ValueError("Source exam has duplicate choice indices or choices")
    answer = exam["answer"].get("rightIndex")
    if type(answer) is not int or answer not in source_indices:
        raise ValueError("Source exam answer does not identify one explicit choice")
    explanation = checked_text(exam["answer"].get("explain", ""), "exam explanation", 8192, True)
    return {"prompt": prompt, "choices": choices, "answerIndex": source_indices.index(answer),
            "explanation": explanation}


def read_records(data):
    if len(data) >= MAX_BYTES:
        raise ValueError("Source file must be smaller than 16 MiB")
    text = data.decode("utf-8-sig").strip()
    if not text:
        raise ValueError("Empty source dictionary")
    # kajweb stores JSON records per line; array-form exports are also explicit.
    if text.startswith("["):
        records = json.loads(text, object_pairs_hook=unique_object)
    else:
        records = [json.loads(line, object_pairs_hook=unique_object) for line in text.splitlines() if line.strip()]
    if not isinstance(records, list) or not records or len(records) > MAX_WORDS:
        raise ValueError("Source dictionary must contain 1 to 50,000 records")
    if any(not isinstance(record, dict) for record in records):
        raise ValueError("Every source dictionary record must be an object")
    return records


def convert_book(data, book_id):
    words = []
    questions = 0
    for number, record in enumerate(read_records(data), 1):
        if record.get("bookId") != book_id:
            raise ValueError(f"{book_id} record {number}: bookId does not match the selected source")
        word = checked_text(record.get("headWord"), "word", 128)
        if any(ord(character) < 32 or 127 <= ord(character) <= 159 for character in word):
            raise ValueError(f"{book_id} record {number}: word contains a control character")
        try:
            content = record["content"]["word"]["content"]
        except (KeyError, TypeError) as error:
            raise ValueError(f"{book_id} record {number}: missing source word content") from error
        if not isinstance(content, dict) or not isinstance(content.get("trans"), list) or not content["trans"]:
            raise ValueError(f"{book_id} record {number}: missing source translations")
        meanings = []
        for translation in content["trans"]:
            if not isinstance(translation, dict):
                raise ValueError("Source translation must be an object")
            meaning = checked_text(translation.get("tranCn"), "Chinese translation", 8192)
            part_of_speech = checked_text(translation.get("pos", ""), "part of speech", 32, True)
            meanings.append(f"{part_of_speech}. {meaning}" if part_of_speech else meaning)
        meaning = checked_text("\n".join(dict.fromkeys(meanings)), "combined meaning", 8192)
        exams = content.get("exam", [])
        if not isinstance(exams, list) or len(exams) > 100:
            raise ValueError("Source exam must be a list with at most 100 questions per word")
        converted = [convert_exam(exam) for exam in exams]
        questions += len(converted)
        if questions > MAX_QUESTIONS:
            raise ValueError("Source question count exceeds 200,000")
        words.append({"word": word, "meaning": meaning, "questions": converted})
    return words


def build_pack(title, books):
    checked_text(title, "pack title", 256)
    words = {}
    for book in books:
        for item in book:
            key = item["word"].lower()
            if key not in words:
                words[key] = {"word": item["word"], "meaning": item["meaning"], "questions": list(item["questions"])}
            else:
                existing = words[key]
                lines = dict.fromkeys(existing["meaning"].splitlines() + item["meaning"].splitlines())
                existing["meaning"] = checked_text("\n".join(lines), "merged meaning", 8192)
                hashes = {sha256(json_bytes(question)) for question in existing["questions"]}
                for question in item["questions"]:
                    digest = sha256(json_bytes(question))
                    if digest not in hashes:
                        existing["questions"].append(question)
                        hashes.add(digest)
                if len(existing["questions"]) > 100:
                    raise ValueError("Merged word exceeds 100 source questions")
    if not words or len(words) > MAX_WORDS:
        raise ValueError("Pack must contain 1 to 50,000 distinct words")
    question_count = sum(len(word["questions"]) for word in words.values())
    if question_count > MAX_QUESTIONS:
        raise ValueError("Pack exceeds 200,000 source questions")
    result = {"title": title, "words": list(words.values())}
    if len(json_bytes(result)) >= MAX_BYTES:
        raise ValueError("Converted pack must be smaller than 16 MiB")
    return result


class GitHubRedirects(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, fp, code, message, headers, new_url):
        checked_url(new_url)
        return super().redirect_request(request, fp, code, message, headers, new_url)


def checked_url(url):
    parsed = urllib.parse.urlsplit(url)
    if (parsed.scheme != "https" or parsed.hostname not in {"api.github.com", "raw.githubusercontent.com"}
            or parsed.username or parsed.password or parsed.port not in (None, 443)):
        raise ValueError("Download URL must use public GitHub HTTPS")


def make_opener(proxy):
    if proxy:
        parsed = urllib.parse.urlsplit(proxy)
        if parsed.scheme not in ("http", "https") or not parsed.hostname or parsed.username or parsed.password:
            raise ValueError("Proxy must be an HTTP(S) URL without embedded credentials")
        handler = urllib.request.ProxyHandler({"http": proxy, "https": proxy})
    else:
        handler = urllib.request.ProxyHandler()
    return urllib.request.build_opener(handler, GitHubRedirects())


def read_http(opener, url):
    checked_url(url)
    request = urllib.request.Request(url, headers={
        "User-Agent": "VORMOR-Vocabulary-Packs/1", "Accept": "application/vnd.github+json"})
    print("GET " + url, flush=True)
    with opener.open(request, timeout=30) as response:
        checked_url(response.geturl())
        if response.status != 200:
            raise ValueError(f"Unexpected HTTP status: {response.status}")
        data = response.read(MAX_BYTES)
        if len(data) >= MAX_BYTES:
            raise ValueError("Download must be smaller than 16 MiB")
        return data


def write_new(path, data):
    if is_link(path):
        raise ValueError("Destination cannot be a symlink or junction: " + str(path))
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("xb") as sink:
        sink.write(data)


def selected_packs(pack_filenames=None):
    if pack_filenames is None:
        return PACKS
    requested = set(pack_filenames)
    known = {filename for filename, _, _ in PACKS}
    if not requested or not requested <= known:
        raise ValueError("Select at least one known pack filename")
    return tuple(pack for pack in PACKS if pack[0] in requested)


def select_books(tree, packs=PACKS):
    if not isinstance(tree, dict) or tree.get("truncated") is not False or not isinstance(tree.get("tree"), list):
        raise ValueError("GitHub tree is incomplete; no source files were selected")
    selected = {}
    for _, _, book_ids in packs:
        for book_id in book_ids:
            matches = [entry for entry in tree["tree"] if entry.get("type") == "blob"
                       and PurePosixPath(entry.get("path", "")).parent == PurePosixPath("book")
                       and PurePosixPath(entry.get("path", "")).name.endswith("_" + book_id + ".zip")]
            if len(matches) != 1:
                raise ValueError(f"Expected one book/*_{book_id}.zip in the pinned repository; found {len(matches)}")
            selected[book_id] = matches[0]
    return selected


def safe_source_path(value):
    path = PurePosixPath(value)
    if not value or path.is_absolute() or ".." in path.parts or "\\" in value or ":" in value:
        raise ValueError("Unsafe GitHub source path")
    return path


def download_blob(opener, commit, entry, stage):
    path = safe_source_path(entry["path"])
    if entry.get("mode") != "100644" or not re.fullmatch(r"[0-9a-f]{40}", entry.get("sha", "")):
        raise ValueError("Only regular GitHub source blobs are accepted")
    url = f"https://raw.githubusercontent.com/{REPOSITORY}/{commit}/{urllib.parse.quote(path.as_posix())}"
    data = read_http(opener, url)
    if type(entry.get("size")) is not int or len(data) != entry["size"] or git_blob_sha1(data) != entry["sha"]:
        raise ValueError("Downloaded source differs from the pinned GitHub blob: " + str(path))
    local = PurePosixPath("sources") / path
    write_new(stage / str(local), data)
    return data, {"path": path.as_posix(), "localPath": local.as_posix(), "url": url,
                  "gitBlobSha1": entry["sha"], "sha256": sha256(data), "bytes": len(data)}


def extract_book(data, book_id, stage):
    """Read the archive's single named JSON member; never extract arbitrary paths."""
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        members = archive.infolist()
        if len(members) != 1 or members[0].filename != book_id + ".json":
            raise ValueError("Source archive must contain only the selected book JSON")
        member = members[0]
        unix_type = (member.external_attr >> 16) & 0o170000
        if member.is_dir() or member.flag_bits & 1 or unix_type not in (0, 0o100000):
            raise ValueError("Source member must be an unencrypted regular file")
        if not 0 < member.file_size < MAX_BYTES:
            raise ValueError("Uncompressed source member must be smaller than 16 MiB")
        raw = archive.read(member)  # zipfile verifies CRC before returning.
        if len(raw) != member.file_size:
            raise ValueError("Uncompressed source size differs from the archive directory")
    local = "sources/extracted/" + book_id + ".json"
    write_new(stage / local, raw)
    return raw, {"memberName": member.filename, "memberLocalPath": local,
                 "memberBytes": len(raw), "memberSha256": sha256(raw)}


def verify_existing(output, commit=None):
    manifest = parse_json((output / "provenance.json").read_bytes())
    if manifest.get("repository") != REPOSITORY or not re.fullmatch(r"[0-9a-f]{40}", manifest.get("commit", "")):
        raise ValueError("Existing provenance does not identify the selected repository and commit")
    if commit and manifest["commit"] != commit:
        raise ValueError("Output already belongs to a different commit; choose a new output directory")
    for entry in manifest["inventory"]:
        path = output / str(safe_source_path(entry["path"]))
        if is_link(path) or not path.is_file():
            raise ValueError("Existing source/output file is missing or linked: " + str(path))
        data = path.read_bytes()
        if len(data) != entry["bytes"] or sha256(data) != entry["sha256"]:
            raise ValueError("Existing file differs and was not replaced: " + str(path))
    print("Existing completed packs match every recorded hash; unchanged.")
    return manifest


def fetch_packs(output, commit=None, proxy=None, pack_filenames=None):
    packs_to_build = selected_packs(pack_filenames)
    output = output.absolute()
    if any(is_link(path) for path in (output, *output.parents)):
        raise ValueError("Output path must not traverse a symlink or junction")
    output.mkdir(parents=True, exist_ok=True)
    if (output / "provenance.json").exists():
        manifest = verify_existing(output, commit)
        present = {pack["path"] for pack in manifest.get("packs", [])}
        missing = {"packs/" + filename for filename, _, _ in packs_to_build} - present
        if missing:
            raise ValueError("Output does not contain the requested packs; choose a new directory: " +
                             ", ".join(sorted(missing)))
        return manifest
    # Interrupted downloads are retained in named staging directories. An
    # explicit later invocation may create a new stage, never replace the old.
    unexpected = [path for path in output.iterdir() if not path.name.startswith(".vocabulary-stage-")]
    if unexpected:
        raise ValueError("Output contains files without completed provenance; choose a new empty directory")
    stage = output / (".vocabulary-stage-" + uuid.uuid4().hex)
    stage.mkdir()
    print("Staging retained if interrupted: " + str(stage), flush=True)
    opener = make_opener(proxy)
    api_base = "https://api.github.com/repos/" + REPOSITORY
    metadata = []

    def api(suffix, name):
        url = api_base + suffix
        data = read_http(opener, url)
        write_new(stage / "metadata" / name, data)
        metadata.append({"path": "metadata/" + name, "url": url, "sha256": sha256(data), "bytes": len(data)})
        return parse_json(data)

    repository = api("", "repository.json")
    reference = commit or PINNED_COMMIT
    resolved = api("/commits/" + urllib.parse.quote(reference, safe=""), "commit.json")
    resolved_commit = resolved.get("sha", "")
    if not re.fullmatch(r"[0-9a-f]{40}", resolved_commit) or commit and resolved_commit != commit:
        raise ValueError("GitHub did not resolve the requested exact commit")
    tree = api("/git/trees/" + resolved_commit + "?recursive=1", "tree.json")
    selected = select_books(tree, packs_to_build)
    sources = []
    converted_books = {}
    for book_id, entry in selected.items():
        data, provenance = download_blob(opener, resolved_commit, entry, stage)
        raw, member_provenance = extract_book(data, book_id, stage)
        words = convert_book(raw, book_id)
        provenance.update(member_provenance)
        provenance.update({"bookId": book_id, "sourceWords": len(words),
                           "sourceQuestions": sum(len(word["questions"]) for word in words)})
        sources.append(provenance)
        converted_books[book_id] = words
    licensing = []
    for entry in tree["tree"]:
        path = entry.get("path", "")
        name = path.lower()
        if entry.get("type") == "blob" and "/" not in path and (
                name in {"readme.md", "readme", "license", "license.md", "license.txt", "copying", "notice", "booklists.txt"}):
            _, provenance = download_blob(opener, resolved_commit, entry, stage)
            licensing.append(provenance)
    packs = []
    for filename, title, book_ids in packs_to_build:
        pack = build_pack(title, [converted_books[book_id] for book_id in book_ids])
        data = json_bytes(pack)
        write_new(stage / "packs" / filename, data)
        packs.append({"path": "packs/" + filename, "title": title, "bookIds": list(book_ids),
                      "words": len(pack["words"]), "questions": sum(len(word["questions"]) for word in pack["words"]),
                      "sha256": sha256(data), "bytes": len(data)})
    inventory = []
    for path in sorted(stage.rglob("*")):
        if path.is_file():
            data = path.read_bytes()
            inventory.append({"path": path.relative_to(stage).as_posix(), "bytes": len(data), "sha256": sha256(data)})
    manifest = {"schemaVersion": 1, "acquiredAtUtc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
                "repository": REPOSITORY, "commit": resolved_commit,
                "commitUrl": f"https://github.com/{REPOSITORY}/commit/{resolved_commit}",
                "repositoryLicenseSpdx": (repository.get("license") or {}).get("spdx_id"),
                "dataLicenseStatus": "Unresolved: repository license is not proof of third-party dictionary data rights",
                "redistributionAllowedByThisAudit": False, "metadata": metadata,
                "licenseEvidence": licensing, "sources": sources, "packs": packs, "inventory": inventory}
    write_new(stage / "provenance.json", json_bytes(manifest))
    for entry in inventory + [{"path": "provenance.json"}]:
        if (output / entry["path"]).exists() or is_link(output / entry["path"]):
            raise ValueError("Existing destination was not replaced: " + entry["path"])
    for entry in inventory + [{"path": "provenance.json"}]:
        target = output / entry["path"]
        target.parent.mkdir(parents=True, exist_ok=True)
        os.link(stage / entry["path"], target)  # Atomic no-replace publication.
    verify_existing(output, resolved_commit)
    # Remove only this invocation's staging links after complete verification.
    for path in sorted(stage.rglob("*"), key=lambda path: len(path.parts), reverse=True):
        path.unlink() if path.is_file() else path.rmdir()
    stage.rmdir()
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True, help="Dedicated host directory; existing data is never replaced")
    parser.add_argument("--commit", default=PINNED_COMMIT, help="Exact kajweb/dict commit; defaults to the audited pinned SHA")
    parser.add_argument("--proxy", help="Optional explicitly selected HTTP(S) proxy URL without credentials")
    parser.add_argument("--pack", action="append", choices=[pack[0] for pack in PACKS],
                        help="Download only this pack; repeat to select several. Default: all packs")
    args = parser.parse_args()
    if args.commit and not re.fullmatch(r"[0-9a-f]{40}", args.commit):
        parser.error("--commit must be a full lowercase 40-character SHA")
    manifest = fetch_packs(args.output, args.commit, args.proxy, args.pack)
    print("Pinned source commit: " + manifest["commit"])
    for pack in manifest["packs"]:
        print(f"{pack['path']}: {pack['words']} words / {pack['questions']} explicit source questions / {pack['bytes']} bytes")
    print("Private download only; this audit does not authorize redistributing dictionary data in a Release.")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, OSError, zipfile.BadZipFile) as error:
        print("Stopped without replacing existing files: " + str(error), file=sys.stderr)
        sys.exit(1)
