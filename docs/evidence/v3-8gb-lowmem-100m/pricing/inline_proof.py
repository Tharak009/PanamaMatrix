"""Bind sampled inline chains to successful calls in the exact HotSpot C2 task."""
import xml.etree.ElementTree as ET


def descriptor(name):
    primitive = dict(boolean="Z", byte="B", char="C", short="S", int="I",
                     long="J", float="F", double="D", void="V")
    if name in primitive:
        return primitive[name]
    if name.startswith("["):
        return name.replace(".", "/")
    return "L" + name.replace(".", "/") + ";"


def chains(path, ids):
    result = {}
    for _, task in ET.iterparse(path, events=("end",)):
        if task.tag != "task":
            continue
        cid = int(task.get("compile_id", "-1"))
        if cid in ids:
            types = {e.get("id"): e.get("name") for e in task.iter()
                     if e.tag in ("klass", "type") and e.get("id")}
            methods = {}
            for e in task.iter("method"):
                try:
                    owner = types[e.get("holder")].replace("/", ".")
                    args = "".join(descriptor(types[a]) for a in e.get("arguments", "").split())
                    methods[e.get("id")] = (owner, e.get("name"), "(" + args + ")" + descriptor(types[e.get("return")]))
                except KeyError:
                    continue
            found = set()

            def walk(parse, prefix):
                method = methods.get(parse.get("method"))
                if method is None:
                    return
                path = (*prefix, method)
                found.add(path)
                call = None
                succeeded = False
                for child in parse:
                    if child.tag == "call":
                        call = child.get("method")
                        succeeded = False
                    elif child.tag == "inline_success":
                        succeeded = True
                    elif child.tag in ("inline_fail", "bc"):
                        call = None
                        succeeded = False
                    elif child.tag == "parse":
                        if succeeded and child.get("method") == call:
                            walk(child, path)
                        call = None
                        succeeded = False

            for parse in task.findall("parse"):
                walk(parse, ())
            result[cid] = found
        task.clear()
    return result


def match_chain(frames, index, frame_name, roots, verified):
    chain = []
    for frame in frames[index:]:
        name = frame_name(frame)
        if not name:
            return None
        chain.append(name)
        if frame.get("type") == "JIT compiled":
            cid = roots.get(name)
            if cid is not None and tuple(reversed(chain)) in verified.get(cid, set()):
                return cid, tuple(reversed(chain))
            return None
        if frame.get("type") != "Inlined":
            return None
    return None
