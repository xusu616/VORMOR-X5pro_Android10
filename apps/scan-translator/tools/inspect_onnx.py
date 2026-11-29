"""Read ONNX identity and initializer types without installing ONNX or loading weights."""
from collections import Counter
from io import BytesIO
from pathlib import Path
import hashlib
import json
import sys


def varint(stream):
    result = 0
    for shift in range(0, 70, 7):
        value = stream.read(1)
        if not value:
            raise ValueError("Truncated protobuf varint")
        result |= (value[0] & 127) << shift
        if value[0] < 128:
            return result
    raise ValueError("Invalid protobuf varint")


def fields(stream, end):
    while stream.tell() < end:
        tag = varint(stream)
        number, wire = tag >> 3, tag & 7
        if number == 0:
            raise ValueError("Not an ONNX protobuf: zero field number")
        if wire == 0:
            yield number, wire, varint(stream)
        elif wire in (1, 5):
            size = 8 if wire == 1 else 4
            stream.seek(size, 1)
        elif wire == 2:
            size = varint(stream)
            start = stream.tell()
            if start + size > end:
                raise ValueError("Truncated protobuf field")
            yield number, wire, (start, size)
            stream.seek(start + size)
        else:
            raise ValueError(f"Unsupported protobuf wire type {wire}")


def read_message(stream, location):
    start, size = location
    stream.seek(start)
    payload = stream.read(size)
    return BytesIO(payload), size


def inspect(path):
    metadata, opsets = {}, []
    types = Counter()
    ir_version = None
    graph = None
    with path.open("rb") as stream:
        for number, wire, value in fields(stream, path.stat().st_size):
            if number == 1 and wire == 0:
                ir_version = value
            elif number == 7 and wire == 2:
                graph = value
            elif number == 8 and wire == 2:
                message, end = read_message(stream, value)
                item = {}
                for key, kind, detail in fields(message, end):
                    if key == 1 and kind == 2:
                        message.seek(detail[0]); item["domain"] = message.read(detail[1]).decode()
                    elif key == 2 and kind == 0:
                        item["version"] = detail
                opsets.append(item)
            elif number == 14 and wire == 2:
                message, end = read_message(stream, value)
                item = {}
                for key, kind, detail in fields(message, end):
                    if key in (1, 2) and kind == 2:
                        message.seek(detail[0]); item[key] = message.read(detail[1]).decode()
                metadata[item[1]] = item[2]
        if graph is None:
            raise ValueError("No ONNX graph")
        start, size = graph
        stream.seek(start)
        for number, wire, value in fields(stream, start + size):
            if number == 5 and wire == 2:
                tensor_start, tensor_size = value
                stream.seek(tensor_start)
                for key, kind, detail in fields(stream, tensor_start + tensor_size):
                    if key == 2 and kind == 0:
                        types[str(detail)] += 1
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return {"path": str(path), "bytes": path.stat().st_size, "sha256": digest.hexdigest(),
            "ir_version": ir_version, "opsets": opsets, "metadata": metadata,
            "initializer_dtype_counts": dict(types)}


if __name__ == "__main__":
    print(json.dumps([inspect(Path(name)) for name in sys.argv[1:]], ensure_ascii=False, indent=2))
