r"""
Сверяет каталог, собранный приложением (CatalogBuilderTest), с UnityPy.

    gradlew testDebugUnitTest -PunityData=<data.unity3d> -PunityOut=<out>
    python tools/check_catalog.py <data.unity3d> <out>

Сравнивает записи catalog.json с extract_textures.py и каждую картинку попиксельно.
"""
import json, os, struct, sys, collections
import numpy as np
import UnityPy

sys.path.insert(0, os.path.dirname(__file__))
import extract_textures as ref


def load_argb(path):
    with open(path, "rb") as f:
        w, h = struct.unpack(">ii", f.read(8))
        px = np.frombuffer(f.read(), dtype=">u4").reshape(h, w)
    a = (px >> 24) & 255; r = (px >> 16) & 255; g = (px >> 8) & 255; b = px & 255
    return np.stack([r, g, b, a], axis=-1).astype(np.uint8)


def main(src, out):
    sys.stdout.reconfigure(encoding="utf-8")
    kt = {e["id"]: e for e in json.load(open(os.path.join(out, "catalog.json"), encoding="utf-8"))["entries"]}

    env = UnityPy.load(src)
    textures, sprites, sr_use = {}, [], collections.Counter()
    for o in env.objects:
        t = o.type.name
        if t == "Texture2D": textures[ref.key(o)] = o
        elif t == "Sprite": sprites.append(o)
        elif t == "SpriteRenderer":
            try:
                d = o.read()
                if d.m_Sprite and d.m_Sprite.path_id: sr_use[ref.key(d.m_Sprite.deref())] += 1
            except Exception: pass
    by_tex, tex_map_use = collections.defaultdict(list), collections.Counter()
    for o in sprites:
        s = o.read()
        if not s.m_RD.texture.path_id: continue
        tid = ref.key(s.m_RD.texture.deref())
        if tid not in textures: continue
        r = s.m_RD.textureRect
        by_tex[tid].append((ref.key(o), s.m_Name, r.x, r.y, r.width, r.height))
        tex_map_use[tid] += sr_use[ref.key(o)]
    for name in sorted({k[0] for k in textures}): ref._files.setdefault(name, len(ref._files))

    bad = []; checked = 0; nopx = []
    seen = set()
    def cmp(eid, expect, img):
        nonlocal checked
        seen.add(eid)
        got = kt.get(eid)
        if got is None: bad.append(f"{eid}: нет в каталоге приложения"); return
        diff = {k: (v, got.get(k)) for k, v in expect.items() if got.get(k) != v}
        if diff: bad.append(f"{eid} {expect['name']}: {diff}")
        p = os.path.join(out, eid + ".argb")
        if not os.path.exists(p): nopx.append(f"{eid} {expect['name']} fmt={expect.get('format')}"); return
        mine = load_argb(p); theirs = np.asarray(img.convert("RGBA"))
        if mine.shape != theirs.shape: bad.append(f"{eid}: размер {mine.shape} != {theirs.shape}"); return
        d = np.abs(mine.astype(int) - theirs.astype(int)).max()
        checked += 1
        if d > 0: bad.append(f"{eid} {expect['name']}: пиксели отличаются (max {d})")

    for tid, o in textures.items():
        d = o.read(); w, h = d.m_Width, d.m_Height
        img = d.image.convert("RGBA")
        sp = by_tex.get(tid, [])
        rects = {tuple(int(round(v)) for v in s[2:6]) for s in sp}
        atlas = len(rects) >= 2
        eid = "t" + ref.uid(tid)
        e = {"kind": "texture", "name": d.m_Name, "w": w, "h": h, "format": int(d.m_TextureFormat),
             "readable": bool(d.m_IsReadable), "mapUse": tex_map_use[tid], "cat": ref.category(d.m_Name)}
        if atlas: e["sprites"] = len(sp)
        cmp(eid, e, img)
        if atlas:
            for pid, sname, x, y, sw, sh in sp:
                x, y, sw, sh = int(round(x)), int(round(y)), int(round(sw)), int(round(sh))
                if sw <= 0 or sh <= 0: continue
                sid = "s" + ref.uid(pid)
                cat = ref.category(d.m_Name) if ref.category(sname) == "other" else ref.category(sname)
                cmp(sid, {"kind": "sprite", "name": sname, "w": sw, "h": sh, "atlas": eid, "atlasName": d.m_Name,
                          "x": x, "y": y, "readable": bool(d.m_IsReadable), "mapUse": sr_use[pid], "cat": cat},
                    img.crop((x, h - y - sh, x + sw, h - y)))

    extra = set(kt) - seen
    print(f"записей: приложение {len(kt)}, UnityPy {len(seen)}; картинок сверено {checked}")
    print(f"без картинки в приложении: {len(nopx)}", *nopx[:10], sep="\n  ")
    print(f"лишние в приложении: {len(extra)}", *list(extra)[:10], sep="\n  ")
    print(f"расхождения: {len(bad)}", *bad[:30], sep="\n  ")
    sys.exit(1 if bad or extra else 0)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
