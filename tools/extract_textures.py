r"""
Извлекает каталог текстур Our Empire Remake для экрана «Текстур пак».

    python -m venv venv && venv\Scripts\pip install UnityPy Pillow
    venv\Scripts\python tools\extract_textures.py <data.unity3d> app\src\main\assets\textures

Пишет:
  catalog.json        список текстур и спрайтов атласов
  prev/<id>.webp      превью (<= 512 px по длинной стороне)
  atlas/<id>.png      атласы в полном размере (нужны для замены отдельных спрайтов)
"""
import json, os, re, sys, shutil, collections
import UnityPy

PREVIEW_MAX = 512

CATEGORIES = [
    ("flags",   r"flag|Atl_Flags"),
    ("troops",  r"Infantry|Cavalry|Aviation|Missile|Troop|Trebuchet|Atl_Troops|soldier|tank|artil|horse|legioner|General_|Admiral_|Camp|Rang|Hands|HeadDress"),
    ("build",   r"Building|UpgradeMini|Fortress|Bunker|Trench"),
    ("map",     r"^Map |^map|Landscape|^Colors|regions|greenland|MapElemets|Countries_Colors|TypeOfGrid"),
    ("icons",   r"UI_Icon|Icon|ico|Ico|ButIco|ICO"),
    ("buttons", r"Button|Panel|Grad|Background|Circle|bg |Light|Decor|1px|UISprite|Cube|Wheel|Locked"),
]

def category(name):
    for cat, rx in CATEGORIES:
        if re.search(rx, name, re.I if cat != "map" else 0):
            return cat
    return "other"

def key(o):
    return (o.assets_file.name, o.path_id)

_files = {}
def uid(k):
    """Короткий стабильный id: номер файла + path_id."""
    f = _files.setdefault(k[0], len(_files))
    return f"{f}_{k[1] & 0xffffffffffffffff:x}"

def main(src, out):
    env = UnityPy.load(src)
    textures, sprites, sr_use = {}, [], collections.Counter()
    for o in env.objects:
        t = o.type.name
        if t == "Texture2D":
            textures[key(o)] = o
        elif t == "Sprite":
            sprites.append(o)
        elif t == "SpriteRenderer":
            try:
                d = o.read()
                if d.m_Sprite and d.m_Sprite.path_id:
                    sr_use[key(d.m_Sprite.deref())] += 1
            except Exception:
                pass

    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(os.path.join(out, "prev"))
    os.makedirs(os.path.join(out, "atlas"))

    # спрайт -> текстура, rect в координатах Unity (y снизу)
    by_tex = collections.defaultdict(list)
    tex_map_use = collections.Counter()
    for o in sprites:
        s = o.read()
        if not s.m_RD.texture.path_id:
            continue
        tid = key(s.m_RD.texture.deref())
        if tid not in textures:
            continue
        r = s.m_RD.textureRect
        by_tex[tid].append((key(o), s.m_Name, r.x, r.y, r.width, r.height))
        tex_map_use[tid] += sr_use[key(o)]

    entries, images = [], {}
    for name in sorted({k[0] for k in textures}):
        _files.setdefault(name, len(_files))
    for tid, o in sorted(textures.items(), key=lambda kv: kv[1].read().m_Name.lower()):
        d = o.read()
        w, h = d.m_Width, d.m_Height
        try:
            img = d.image.convert("RGBA")
        except Exception as e:
            print("skip", d.m_Name, e)
            continue
        images[tid] = img
        sp = by_tex.get(tid, [])
        # атлас = несколько разных спрайтов на одной текстуре
        rects = {tuple(int(round(v)) for v in s[2:6]) for s in sp}
        atlas = len(rects) >= 2
        eid = "t" + uid(tid)
        prev = img.copy()
        prev.thumbnail((PREVIEW_MAX, PREVIEW_MAX))
        lossless = max(w, h) <= PREVIEW_MAX
        prev.save(os.path.join(out, "prev", eid + ".webp"), "WEBP",
                  lossless=lossless, quality=90 if not lossless else 100, method=6)
        e = {
            "id": eid, "kind": "texture", "name": d.m_Name, "w": w, "h": h,
            "format": int(d.m_TextureFormat), "readable": bool(d.m_IsReadable),
            "mapUse": tex_map_use[tid], "cat": category(d.m_Name),
        }
        if atlas:
            e["sprites"] = len(sp)
            img.save(os.path.join(out, "atlas", eid + ".png"), optimize=True)
        entries.append(e)

        if atlas:
            for pid, sname, x, y, sw, sh in sorted(sp, key=lambda s: s[1].lower()):
                x, y, sw, sh = int(round(x)), int(round(y)), int(round(sw)), int(round(sh))
                if sw <= 0 or sh <= 0:
                    continue
                crop = img.crop((x, h - y - sh, x + sw, h - y))
                sid = "s" + uid(pid)
                crop.save(os.path.join(out, "prev", sid + ".webp"), "WEBP", lossless=True, method=6)
                cat = category(d.m_Name) if category(sname) == "other" else category(sname)
                entries.append({
                    "id": sid, "kind": "sprite", "name": sname, "w": sw, "h": sh,
                    "atlas": eid, "atlasName": d.m_Name, "x": x, "y": y,
                    "readable": bool(d.m_IsReadable), "mapUse": sr_use[pid], "cat": cat,
                })

    with open(os.path.join(out, "catalog.json"), "w", encoding="utf-8") as f:
        json.dump({"game": "com.SKGames.OurEmpireRemake", "entries": entries}, f,
                  ensure_ascii=False, separators=(",", ":"))
    c = collections.Counter((e["kind"], e["cat"]) for e in entries)
    print(len(entries), "entries"); print(sorted(c.items()))

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
