// RedModTextures — загрузчик текстур-паков EmpireForge для Our Empire Remake.
//
// Приложение готовит паки в папке плагинов:
//
//   BepInEx/plugins/RedModTextures/RedModTextures.dll      (этот плагин)
//   BepInEx/plugins/RedModTextures/packs/<pack>/manifest.tsv
//   BepInEx/plugins/RedModTextures/packs/<pack>/<file>.rgba.gz
//
// manifest.tsv: строка на текстуру — "имя<TAB>ширина<TAB>высота<TAB>файл".
// Файл — gzip сырых пикселей RGBA32, строки снизу вверх (как в Unity).
// PNG сюда не попадает: ImageConversion.LoadImage в этой сборке Unity вырезан,
// поэтому PNG декодирует приложение.
//
// Как подменяется текстура (по очереди, пока не сработает):
//   1. на месте: Reinitialize(RGBA32) + запись пикселей + ApplyImpl.
//      Результат проверяется чтением с GPU (Blit -> ReadPixels).
//      Работает везде: UI, спрайты карты, атласы флагов.
//   2. подмена ссылки: Image.mainTexture (Harmony), RawImage.texture,
//      Material._MainTex, а для SpriteRenderer — в нативном Sprite ID текстуры
//      меняется на ID замены (Sprite.Create и SetPropertyBlock вырезаны).
//
// Итог пишется в BepInEx/plugins/RedModTextures/status.txt — приложение
// показывает его в окне текстур-пака.
//
// Самопроверка спрайтов (SpriteCheck): при каждом запуске плагин один раз
// пробует перенаправить реальный спрайт игры на пробную текстуру и сразу
// возвращает как было. Итог — в заголовке status.txt (spriteCheck=ok/fail,
// spriteCheckInfo=...): если после обновления игры раскладка нативного Sprite
// поменялась, приложение покажет это, а не будет молча ничего не менять.
// Последняя рабочая раскладка хранится в RedModTextures/sprite_layout.txt.
//
// SpriteFactory — замена вырезанного Sprite.Create (клон спрайта-шаблона
// со своей текстурой). Проверка: создать пустой файл
// RedModTextures/spritetest — итог появится в status.txt (spriteFactory=...).

using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Compression;
using System.Runtime.InteropServices;
using System.Text;
using BepInEx;
using BepInEx.Logging;
using BepInEx.Unity.IL2CPP;
using HarmonyLib;
using Il2CppInterop.Runtime;
using Il2CppInterop.Runtime.InteropTypes.Arrays;
using UnityEngine;
using UnityEngine.UI;

namespace RedModTextures
{
    [BepInPlugin("com.redmod.textures", "RedMod Texture Packs", Version)]
    public class TexturesPlugin : BasePlugin
    {
        public const string Version = "1.0.7";

        public override void Load()
        {
            try
            {
                Engine.Init(Log);
            }
            catch (Exception e) { Log.LogError("[Textures] init: " + e); return; }

            if (Engine.Count == 0 && !File.Exists(Path.Combine(Engine.Root, "spritetest")))
            {
                Log.LogInfo("[Textures] нет включённых паков");
                return;
            }

            // MonoMod (под HarmonyX) на Android пишет и грузит через dlopen
            // вспомогательный .so из $XDG_CACHE_HOME или $HOME/.cache.
            // В FusionCore HOME=/data (нет доступа), а из /storage Android .so не грузит.
            // Нужна приватная папка процесса: /data/data/<пакет>/cache.
            try
            {
                var dir = PrivateCacheDir();
                if (dir != null)
                {
                    foreach (var v in new[] { "HOME", "XDG_CACHE_HOME", "TMPDIR", "TMP", "TEMP" })
                        Environment.SetEnvironmentVariable(v, dir);
                    Log.LogInfo("[Textures] tmp: " + dir);
                }
                else Log.LogWarning("[Textures] нет приватной папки для Harmony");
            }
            catch (Exception e) { Log.LogWarning("[Textures] tmp dir: " + e.Message); }

            try
            {
                var h = new Harmony("com.redmod.textures");
                h.Patch(AccessTools.PropertyGetter(typeof(Image), "mainTexture"),
                    postfix: new HarmonyMethod(typeof(Engine), nameof(Engine.ImageMainTexturePostfix)));
                Engine.ImagePatched = true;
            }
            catch (Exception e) { Log.LogWarning("[Textures] Image patch: " + e); }

            try
            {
                Il2CppInterop.Runtime.Injection.ClassInjector.RegisterTypeInIl2Cpp<TextureApplier>();
                AddComponent<TextureApplier>();
            }
            catch (Exception e) { Log.LogError("[Textures] applier: " + e); }
        }

        private string PrivateCacheDir()
        {
            var candidates = new List<string>();
            try
            {
                var cmd = File.ReadAllText("/proc/self/cmdline").Split('\0')[0].Split(':')[0].Trim();
                if (cmd.Length > 0)
                {
                    candidates.Add("/data/data/" + cmd + "/cache/redmod");
                    candidates.Add("/data/user/0/" + cmd + "/cache/redmod");
                }
            }
            catch { }
            try
            {
                var t = Application.temporaryCachePath;
                if (!string.IsNullOrEmpty(t) && t.StartsWith("/data/")) candidates.Add(Path.Combine(t, "redmod"));
            }
            catch { }

            foreach (var c in candidates)
            {
                try
                {
                    Directory.CreateDirectory(c);
                    var probe = Path.Combine(c, ".probe");
                    File.WriteAllText(probe, "ok");
                    File.Delete(probe);
                    return c;
                }
                catch (Exception e) { Log.LogInfo("[Textures] tmp " + c + ": " + e.Message); }
            }
            return null;
        }
    }

    internal sealed class Entry
    {
        public string Name;
        public int W, H;
        public string File;
        public string Pack;
        public byte[] Pixels;          // лениво
        public Texture2D Replacement;  // для подмены ссылок
        public FilterMode Filter = FilterMode.Bilinear;
        public string Result;          // для status.txt
    }

    internal static class Engine
    {
        public static ManualLogSource Log;
        public static bool ImagePatched;

        public static string Root;
        private static readonly Dictionary<string, Entry> Entries = new Dictionary<string, Entry>();

        // нативный указатель оригинала -> замена (только где не вышло «на месте»)
        private static readonly Dictionary<IntPtr, Texture2D> Swap = new Dictionary<IntPtr, Texture2D>();
        private static readonly HashSet<IntPtr> Seen = new HashSet<IntPtr>();
        public static int SwapVersion;

        public static string SpriteStatus;

        public static int Count => Entries.Count;
        public static bool HasSwaps => Swap.Count > 0;

        public static void Init(ManualLogSource log)
        {
            Log = log;
            Root = Path.Combine(Paths.PluginPath, "RedModTextures");
            var packs = Path.Combine(Root, "packs");
            if (!Directory.Exists(packs)) return;

            var dirs = Directory.GetDirectories(packs);
            Array.Sort(dirs, StringComparer.OrdinalIgnoreCase);   // поздний пак перекрывает ранний
            foreach (var dir in dirs)
            {
                var manifest = Path.Combine(dir, "manifest.tsv");
                if (!System.IO.File.Exists(manifest)) continue;
                var pack = Path.GetFileName(dir);
                int n = 0;
                foreach (var line in System.IO.File.ReadAllLines(manifest, Encoding.UTF8))
                {
                    var p = line.Split('\t');
                    if (p.Length < 4 || line.StartsWith("#")) continue;
                    int w, h;
                    if (!int.TryParse(p[1], out w) || !int.TryParse(p[2], out h)) continue;
                    Entries[p[0]] = new Entry { Name = p[0], W = w, H = h, File = Path.Combine(dir, p[3]), Pack = pack };
                    n++;
                }
                Log.LogInfo("[Textures] пак " + pack + ": " + n);
            }
        }

        private static byte[] LoadPixels(Entry e)
        {
            if (e.Pixels != null) return e.Pixels;
            var expected = e.W * e.H * 4;
            using (var fs = System.IO.File.OpenRead(e.File))
            using (var gz = new GZipStream(fs, CompressionMode.Decompress))
            {
                var buf = new byte[expected];
                int off = 0, r;
                while (off < expected && (r = gz.Read(buf, off, expected - off)) > 0) off += r;
                if (off != expected) throw new Exception("размер данных " + off + " != " + expected);
                e.Pixels = buf;
            }
            return e.Pixels;
        }

        /// Проходит по загруженным текстурам и применяет замены к новым.
        public static int Scan()
        {
            int applied = 0;
            var all = Resources.FindObjectsOfTypeAll(Il2CppType.Of<Texture2D>());
            for (int i = 0; i < all.Length; i++)
            {
                var tex = all[i].TryCast<Texture2D>();
                if (tex == null) continue;
                var ptr = tex.Pointer;
                if (Seen.Contains(ptr)) continue;
                Seen.Add(ptr);

                Entry e;
                string name;
                try { name = tex.name; } catch { continue; }
                if (name == null || !Entries.TryGetValue(name, out e)) continue;
                if (e.Replacement != null && e.Replacement.Pointer == ptr) continue;

                Apply(tex, e);
                applied++;
            }
            if (applied > 0) WriteStatus();
            return applied;
        }

        private static void Apply(Texture2D tex, Entry e)
        {
            byte[] px;
            try { px = LoadPixels(e); }
            catch (Exception ex)
            {
                e.Result = "fail\tфайл: " + ex.Message;
                Log.LogWarning("[Textures] " + e.Name + ": " + ex.Message);
                return;
            }

            string how = null;
            try
            {
                if (WriteInPlace(tex, e, px))
                {
                    if (Verify(tex, e, px)) how = "inplace";
                    else Log.LogInfo("[Textures] " + e.Name + ": записано, но на GPU старая картинка");
                }
            }
            catch (Exception ex) { Log.LogInfo("[Textures] " + e.Name + " на месте: " + ex.Message); }

            if (how == null)
            {
                try
                {
                    if (!Alive(e.Replacement))
                    {
                        e.Filter = tex.filterMode;
                        e.Replacement = CreateReplacement(e, px);
                    }
                    Swap[tex.Pointer] = e.Replacement;
                    SwapVersion++;
                    how = ImagePatched ? "swap" : "swap\tпатч UI не встал — только материалы/RawImage";
                }
                catch (Exception ex) { how = "fail\t" + ex.Message; }
            }

            e.Result = how;
            Log.LogInfo("[Textures] " + e.Name + " (" + e.Pack + "): " + how);
        }

        private static bool Alive(Texture2D t)
        {
            if (ReferenceEquals(t, null)) return false;
            try { return !t.WasCollected && t != null; }   // != null у Unity проверяет, не уничтожен ли объект
            catch { return false; }
        }

        // Своя текстура не упомянута ни в одной сцене, поэтому при загрузке
        // партии Resources.UnloadUnusedAssets её уничтожает (флаги становятся белыми).
        // DontUnloadUnusedAsset это запрещает.
        private static Texture2D CreateReplacement(Entry e, byte[] px)
        {
            var r = new Texture2D(e.W, e.H, TextureFormat.RGBA32, false);
            r.name = e.Name + " (redmod)";
            r.filterMode = e.Filter;
            r.hideFlags = HideFlags.DontUnloadUnusedAsset;
            if (Fill(r, px) == null) throw new Exception("не удалось записать замену");
            Seen.Add(r.Pointer);
            return r;
        }

        /// Если замену всё-таки уничтожили — пересоздаёт и перепривязывает.
        public static void KeepReplacementsAlive()
        {
            foreach (var e in Entries.Values)
            {
                if (ReferenceEquals(e.Replacement, null) || Alive(e.Replacement)) continue;
                var old = e.Replacement.Pointer;
                try
                {
                    var r = CreateReplacement(e, LoadPixels(e));
                    var keys = new List<IntPtr>();
                    foreach (var kv in Swap) if (kv.Value.Pointer == old) keys.Add(kv.Key);
                    foreach (var k in keys) Swap[k] = r;
                    e.Replacement = r;
                    SwapVersion++;
                    Log.LogInfo("[Textures] " + e.Name + ": замена пересоздана");
                }
                catch (Exception ex) { Log.LogWarning("[Textures] " + e.Name + " пересоздать: " + ex.Message); }
            }
        }

        // Пишет пиксели в саму текстуру игры. Managed-проверки isReadable
        // обходим, вызывая *Impl-методы напрямую (Il2CppInterop их открывает).
        private static bool WriteInPlace(Texture2D tex, Entry e, byte[] px)
        {
            var diag = new StringBuilder();
            diag.Append("было ").Append(tex.width).Append('x').Append(tex.height)
                .Append(' ').Append(tex.format).Append(" readable=").Append(tex.isReadable);

            // У нечитаемой текстуры нет копии пикселей в памяти — Reinitialize
            // заводит её заново (даже если размер и формат уже совпадают).
            bool re = false;
            try { re = tex.Reinitialize(e.W, e.H, TextureFormat.RGBA32, false); }
            catch (Exception ex) { diag.Append("; Reinitialize: ").Append(ex.Message); }
            diag.Append("; reinit=").Append(re).Append(" readable=").Append(tex.isReadable);

            string how = Fill(tex, px, diag);
            Log.LogInfo("[Textures] " + e.Name + ": " + diag + " -> " + (how ?? "не записано"));
            return how != null;
        }

        /// Пишет пиксели, перебирая способы. Возвращает название сработавшего или null.
        private static string Fill(Texture2D tex, byte[] px, StringBuilder diag = null)
        {
            string how = null;
            var h = GCHandle.Alloc(px, GCHandleType.Pinned);
            try
            {
                try
                {
                    if (tex.SetPixelDataImpl(h.AddrOfPinnedObject(), 0, 1, px.Length, 0)) how = "SetPixelData";
                }
                catch (Exception ex) { diag?.Append("; SetPixelData: ").Append(ex.Message); }

                if (how == null)
                {
                    try
                    {
                        var dst = tex.GetWritableImageData(0);
                        var size = (long)tex.GetImageDataSize();
                        diag?.Append("; image=").Append(dst != IntPtr.Zero).Append('/').Append(size);
                        if (dst != IntPtr.Zero && size >= px.Length)
                        {
                            Marshal.Copy(px, 0, dst, px.Length);
                            how = "ImageData";
                        }
                    }
                    catch (Exception ex) { diag?.Append("; ImageData: ").Append(ex.Message); }
                }
            }
            finally { h.Free(); }

            if (how == null)
            {
                try
                {
                    // SetAllPixels32 — нативная часть SetPixels32 без managed-проверки isReadable
                    int n = px.Length / 4;
                    var arr = new Il2CppStructArray<Color32>(n);
                    Marshal.Copy(px, 0, arr.Pointer + 4 * IntPtr.Size, px.Length);
                    tex.SetAllPixels32(arr, 0);
                    how = "SetAllPixels32";
                }
                catch (Exception ex) { diag?.Append("; SetAllPixels32: ").Append(ex.Message); }
            }

            if (how == null) return null;
            try { tex.ApplyImpl(false, false); }
            catch (Exception ex) { diag?.Append("; Apply: ").Append(ex.Message); return null; }
            return how;
        }

        // Читает несколько пикселей с GPU и сравнивает с тем, что записали.
        private static bool Verify(Texture2D tex, Entry e, byte[] px)
        {
            var rt = RenderTexture.GetTemporary(e.W, e.H, 0);
            var prev = RenderTexture.active;
            try
            {
                Graphics.Blit(tex, rt);
                RenderTexture.active = rt;
                var probe = new Texture2D(1, 1, TextureFormat.RGBA32, false);
                int checks = 0, good = 0;
                for (int k = 0; k < 9; k++)
                {
                    int x = (int)((k % 3 + 0.5f) / 3f * e.W);
                    int y = (int)((k / 3 + 0.5f) / 3f * e.H);
                    int i = (y * e.W + x) * 4;
                    if (px[i + 3] < 200) continue;           // прозрачные точки неинформативны
                    probe.ReadPixels(new Rect(x, y, 1, 1), 0, 0, false);
                    var c = probe.GetPixel(0, 0);
                    checks++;
                    if (Near(c.r, px[i]) && Near(c.g, px[i + 1]) && Near(c.b, px[i + 2])) good++;
                }
                UnityEngine.Object.Destroy(probe);
                // нечего сравнивать — считаем, что записалось
                return checks == 0 || good * 3 >= checks * 2;
            }
            finally
            {
                RenderTexture.active = prev;
                RenderTexture.ReleaseTemporary(rt);
            }
        }

        private static bool Near(float v, byte b)
        {
            return Math.Abs(v * 255f - b) <= 24f;
        }

        // ----- подмена ссылок -----

        public static void ImageMainTexturePostfix(ref Texture __result)
        {
            if (__result == null || Swap.Count == 0) return;
            Texture2D r;
            if (Swap.TryGetValue(__result.Pointer, out r)) __result = r;
        }

        public static void RefreshReferences()
        {
            if (Swap.Count == 0) return;

            if (ImagePatched)
            {
                var imgs = Resources.FindObjectsOfTypeAll(Il2CppType.Of<Image>());
                for (int i = 0; i < imgs.Length; i++)
                {
                    var img = imgs[i].TryCast<Image>();
                    var sp = img == null ? null : img.sprite;
                    if (sp == null) continue;
                    var t = sp.texture;
                    if (t != null && Swap.ContainsKey(t.Pointer)) img.SetMaterialDirty();
                }
            }

            var raws = Resources.FindObjectsOfTypeAll(Il2CppType.Of<RawImage>());
            for (int i = 0; i < raws.Length; i++)
            {
                var raw = raws[i].TryCast<RawImage>();
                var t = raw == null ? null : raw.texture;
                Texture2D r;
                if (t != null && Swap.TryGetValue(t.Pointer, out r)) raw.texture = r;
            }

            var mats = Resources.FindObjectsOfTypeAll(Il2CppType.Of<Material>());
            for (int i = 0; i < mats.Length; i++)
            {
                var m = mats[i].TryCast<Material>();
                Texture t = null;
                try { t = m == null ? null : m.mainTexture; } catch { }
                Texture2D r;
                if (t != null && Swap.TryGetValue(t.Pointer, out r)) m.SetTexture("_MainTex", r);
            }
        }

        // SpriteRenderer берёт текстуру прямо из спрайта. Sprite.Create,
        // Renderer.SetPropertyBlock и их нативные вызовы из сборки вырезаны,
        // поэтому правим сам спрайт: в нативном объекте Sprite текстура лежит
        // как PPtr (instanceID). Меняем ID оригинала на ID замены — и спрайт
        // везде (карта и UI) рисуется заменой. UV не меняются: замена должна
        // повторять раскладку оригинала.
        //
        // Смещение ищем без знания раскладки: берём только те, где ID оригинала
        // лежит у ВСЕХ спрайтов этой текстуры, и проверяем, что sprite.texture
        // после записи действительно стал заменой.
        private const int ScanBytes = 2048;

        private sealed class PatchedSprite
        {
            public Sprite Sprite;
            public IntPtr Orig;
            public List<int> Offsets;
            public int Written;
        }

        private static readonly Dictionary<IntPtr, List<int>> SpriteOffsets = new Dictionary<IntPtr, List<int>>();
        private static readonly HashSet<IntPtr> BadTextures = new HashSet<IntPtr>();
        private static readonly Dictionary<IntPtr, PatchedSprite> Patched = new Dictionary<IntPtr, PatchedSprite>();

        /// Перенаправляет спрайты подменённых текстур на замену. Возвращает число новых.
        public static int RefreshSprites()
        {
            if (Swap.Count == 0) return 0;
            RepatchRecreated();

            var groups = new Dictionary<IntPtr, List<Sprite>>();
            var all = Resources.FindObjectsOfTypeAll(Il2CppType.Of<Sprite>());
            for (int i = 0; i < all.Length; i++)
            {
                var sp = all[i].TryCast<Sprite>();
                if (sp == null) continue;
                Texture2D tex;
                try { tex = sp.texture; } catch { continue; }
                if (tex == null || !Swap.ContainsKey(tex.Pointer) || BadTextures.Contains(tex.Pointer)) continue;
                List<Sprite> g;
                if (!groups.TryGetValue(tex.Pointer, out g)) groups[tex.Pointer] = g = new List<Sprite>();
                g.Add(sp);
            }
            if (groups.Count == 0) return 0;

            int done = 0;
            var fresh = new HashSet<IntPtr>();
            foreach (var kv in groups)
            {
                var r = Swap[kv.Key];
                if (!Alive(r)) continue;
                var orig = kv.Value[0].texture;
                int origId = orig.GetInstanceID(), replId = r.GetInstanceID();

                List<int> offs;
                if (!SpriteOffsets.TryGetValue(kv.Key, out offs))
                {
                    offs = FindOffsets(kv.Value, orig, origId, replId, r);
                    if (offs == null)
                    {
                        BadTextures.Add(kv.Key);
                        SpriteStatus = "не найдено поле текстуры в Sprite (" + orig.name + ")";
                        Log.LogWarning("[Textures] " + SpriteStatus);
                        MarkMap(orig.name, "swap\tкарта: не найдено поле текстуры в Sprite");
                        WriteStatus();
                        continue;
                    }
                    SpriteOffsets[kv.Key] = offs;
                    Log.LogInfo("[Textures] " + orig.name + ": ID текстуры в Sprite по смещениям " + string.Join(",", offs));
                }

                int groupDone = 0;
                foreach (var sp in kv.Value)
                {
                    var p = sp.m_CachedPtr;
                    bool ok = true;
                    foreach (var o in offs) if (Marshal.ReadInt32(p, o) != origId) { ok = false; break; }
                    if (!ok) continue;   // раскладка не та — не трогаем
                    foreach (var o in offs) Marshal.WriteInt32(p, o, replId);
                    Texture2D now = null;
                    try { now = sp.texture; } catch { }
                    if (now == null || now.Pointer != r.Pointer)
                    {
                        foreach (var o in offs) Marshal.WriteInt32(p, o, origId);
                        continue;
                    }
                    Patched[p] = new PatchedSprite { Sprite = sp, Orig = kv.Key, Offsets = offs, Written = replId };
                    fresh.Add(sp.Pointer);
                    done++;
                    groupDone++;
                }
                if (groupDone > 0) MarkMap(orig.name, "swap+map");
            }

            if (done > 0)
            {
                Redraw(fresh);
                SpriteStatus = "patched " + Patched.Count;
                Log.LogInfo("[Textures] спрайтов перенаправлено на замену: " + done);
                WriteStatus();
            }
            return done;
        }

        // Итог по карте для пака: swap+map — спрайты (а с ними карта) рисуют замену.
        private static void MarkMap(string texName, string result)
        {
            Entry e;
            if (texName != null && Entries.TryGetValue(texName, out e) && e.Result != null && e.Result.StartsWith("swap"))
                e.Result = result;
        }

        // Смещения, где ID оригинала есть у всех спрайтов группы; хотя бы одно
        // должно само по себе переключать sprite.texture на замену.
        private static List<int> FindOffsets(List<Sprite> sprites, Texture2D orig, int origId, int replId, Texture2D repl)
        {
            var texHeader = orig.m_CachedPtr;
            List<int> common = null;
            int n = Math.Min(sprites.Count, 64);
            for (int s = 0; s < n; s++)
            {
                var p = sprites[s].m_CachedPtr;
                if (p == IntPtr.Zero) return null;
                var found = new List<int>();
                for (int o = 0; o < ScanBytes; o += 4)
                {
                    var a = p + o;
                    // не путать с полем m_InstanceID самой текстуры, если она лежит рядом
                    if ((long)a >= (long)texHeader && (long)a < (long)texHeader + 64) continue;
                    if (Marshal.ReadInt32(a) == origId) found.Add(o);
                }
                if (common == null) common = found;
                else common.RemoveAll(o => !found.Contains(o));
                if (common.Count == 0) return null;
            }
            if (common == null || common.Count == 0) return null;
            // одиночный спрайт — пересечение ничего не отсеяло, берём только проверенные смещения
            var probe = sprites[0];
            var pp = probe.m_CachedPtr;
            var working = new List<int>();
            foreach (var o in common)
            {
                Marshal.WriteInt32(pp, o, replId);
                Texture2D now = null;
                try { now = probe.texture; } catch { }
                Marshal.WriteInt32(pp, o, origId);
                if (now != null && now.Pointer == repl.Pointer) working.Add(o);
            }
            if (working.Count == 0) return null;
            return n > 1 ? common : working;
        }

        // Рендереры и Image кэшируют текстуру спрайта — переставляем спрайт.
        private static void Redraw(HashSet<IntPtr> sprites)
        {
            var srs = Resources.FindObjectsOfTypeAll(Il2CppType.Of<SpriteRenderer>());
            for (int i = 0; i < srs.Length; i++)
            {
                var sr = srs[i].TryCast<SpriteRenderer>();
                if (sr == null) continue;
                try
                {
                    var sp = sr.sprite;
                    if (sp == null || !sprites.Contains(sp.Pointer)) continue;
                    sr.sprite = null;
                    sr.sprite = sp;
                }
                catch { }
            }
            var imgs = Resources.FindObjectsOfTypeAll(Il2CppType.Of<Image>());
            for (int i = 0; i < imgs.Length; i++)
            {
                var img = imgs[i].TryCast<Image>();
                try
                {
                    var sp = img == null ? null : img.sprite;
                    if (sp != null && sprites.Contains(sp.Pointer)) img.SetMaterialDirty();
                }
                catch { }
            }
        }

        // Если замену пересоздали — в спрайтах лежит ID уничтоженной текстуры.
        private static void RepatchRecreated()
        {
            var dead = new List<IntPtr>();
            var redraw = new HashSet<IntPtr>();
            foreach (var kv in Patched)
            {
                var ps = kv.Value;
                if (ReferenceEquals(ps.Sprite, null) || ps.Sprite.WasCollected || ps.Sprite == null) { dead.Add(kv.Key); continue; }
                Texture2D r;
                if (!Swap.TryGetValue(ps.Orig, out r) || !Alive(r)) continue;
                int id = r.GetInstanceID();
                if (id == ps.Written) continue;
                var p = ps.Sprite.m_CachedPtr;
                foreach (var o in ps.Offsets)
                    if (Marshal.ReadInt32(p, o) == ps.Written) Marshal.WriteInt32(p, o, id);
                ps.Written = id;
                redraw.Add(ps.Sprite.Pointer);
            }
            foreach (var k in dead) Patched.Remove(k);
            if (redraw.Count > 0) Redraw(redraw);
        }

        public static void WriteStatus()
        {
            try
            {
                var sb = new StringBuilder();
                sb.Append("# ").Append(DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss"))
                  .Append("\timagePatch=").Append(ImagePatched ? "ok" : "no")
                  .Append("\tplugin=").Append(TexturesPlugin.Version)
                  .Append("\tsprites=").Append(SpriteStatus ?? "-")
                  .Append("\tspriteCheck=").Append(SpriteCheck.State ?? "pending");
                if (SpriteCheck.Info != null)
                    sb.Append("\tspriteCheckInfo=").Append(SpriteCheck.Info.Replace('\t', ' ').Replace('\n', ' '));
                if (SpriteFactory.TestResult != null) sb.Append("\tspriteFactory=").Append(SpriteFactory.TestResult);
                sb.Append('\n');
                foreach (var e in Entries.Values)
                    sb.Append(e.Name).Append('\t').Append(e.Result ?? "pending").Append('\n');
                System.IO.File.WriteAllText(Path.Combine(Root, "status.txt"), sb.ToString(), Encoding.UTF8);
            }
            catch (Exception ex) { Log.LogWarning("[Textures] status: " + ex.Message); }
        }
    }

    /// <summary>
    /// Замена вырезанного Sprite.Create.
    ///
    /// Нативный Sprite.Create в сборке игры вырезан вместе с icall, поэтому
    /// новый спрайт делается клонированием существующего (Object.Instantiate)
    /// и записью ID нужной текстуры в нативный объект клона. Клон свой —
    /// оригинал и другие спрайты атласа не меняются.
    ///
    /// Ограничение: геометрия (вершины и UV) берётся у шаблона и не меняется.
    /// Поэтому Create работает, только если среди загруженных спрайтов есть
    /// шаблон с тем же rect, pivot и pixelsPerUnit на текстуре того же размера.
    /// Иначе возвращается null, причина — в LastError.
    /// </summary>
    public static class SpriteFactory
    {
        public static string LastError;

        // Раскладка нативного Sprite одна на сборку — смещения находим один раз.
        private static List<int> _texOffsets;
        private const int ScanBytes = 2048;

        /// Аналог Sprite.Create(texture, rect, pivot, pixelsPerUnit); pivot — нормализованный (0..1).
        public static Sprite Create(Texture2D texture, Rect rect, Vector2 pivot, float pixelsPerUnit = 100f)
        {
            LastError = null;
            if (texture == null) { LastError = "texture == null"; return null; }
            var template = FindTemplate(texture.width, texture.height, rect, pivot, pixelsPerUnit);
            if (template == null)
            {
                LastError = "нет загруженного спрайта-шаблона с rect " + rect + ", pivot " + pivot +
                            ", ppu " + pixelsPerUnit + " на текстуре " + texture.width + "x" + texture.height;
                return null;
            }
            return CloneWithTexture(template, texture);
        }

        /// Копия спрайта template, которая рисуется текстурой texture.
        /// texture должна повторять раскладку текстуры шаблона (тот же размер, тот же rect).
        public static Sprite CloneWithTexture(Sprite template, Texture2D texture)
        {
            LastError = null;
            if (template == null || texture == null) { LastError = "template или texture == null"; return null; }

            Texture2D origTex;
            try { origTex = template.texture; } catch (Exception e) { LastError = "template.texture: " + e.Message; return null; }
            if (origTex == null) { LastError = "у шаблона нет текстуры"; return null; }

            Sprite clone;
            // через Object, чтобы не попасть в generic Instantiate<T> (у Il2CppInterop он капризнее)
            try { clone = UnityEngine.Object.Instantiate((UnityEngine.Object)template).TryCast<Sprite>(); }
            catch (Exception e) { LastError = "Instantiate: " + e.Message; return null; }
            if (clone == null) { LastError = "Instantiate вернул не Sprite"; return null; }

            clone.name = template.name + " (redmod)";
            clone.hideFlags = HideFlags.DontUnloadUnusedAsset;

            if (texture.Pointer == origTex.Pointer) return clone;

            int origId = origTex.GetInstanceID(), newId = texture.GetInstanceID();
            var p = clone.m_CachedPtr;
            if (p == IntPtr.Zero) { Fail(clone, "у клона нет нативного объекта"); return null; }

            string why;
            if (_texOffsets == null) _texOffsets = FindTextureOffsets(clone, origTex, texture, origId, newId, out why);
            if (_texOffsets == null) { Fail(clone, "не найдено поле текстуры в Sprite"); return null; }

            foreach (var o in _texOffsets)
            {
                if (Marshal.ReadInt32(p, o) != origId) { Fail(clone, "раскладка Sprite не совпала (смещение " + o + ")"); return null; }
            }
            foreach (var o in _texOffsets) Marshal.WriteInt32(p, o, newId);

            Texture2D now = null;
            try { now = clone.texture; } catch { }
            if (now == null || now.Pointer != texture.Pointer) { Fail(clone, "после записи sprite.texture не стал новой текстурой"); return null; }

            // шаблон должен остаться как был
            Texture2D still = null;
            try { still = template.texture; } catch { }
            if (still == null || still.Pointer != origTex.Pointer)
            {
                LastError = "запись задела шаблон — клон делит с ним данные";
                foreach (var o in _texOffsets) Marshal.WriteInt32(p, o, origId);
                _texOffsets = null;
                UnityEngine.Object.Destroy(clone);
                return null;
            }
            return clone;
        }

        private static void Fail(Sprite clone, string why)
        {
            LastError = why;
            try { UnityEngine.Object.Destroy(clone); } catch { }
        }

        // Пробуем смещения, где лежит ID старой текстуры. Каждая пробная запись
        // сразу откатывается, так что годится и для живого спрайта игры.
        internal static List<int> FindTextureOffsets(Sprite clone, Texture2D origTex, Texture2D newTex, int origId, int newId, out string why)
        {
            why = null;
            var p = clone.m_CachedPtr;
            if (p == IntPtr.Zero) { why = "у спрайта нет нативного объекта"; return null; }
            var texHeader = origTex.m_CachedPtr;
            var candidates = new List<int>();
            for (int o = 0; o < ScanBytes; o += 4)
            {
                var a = p + o;
                if ((long)a >= (long)texHeader && (long)a < (long)texHeader + 64) continue;
                if (Marshal.ReadInt32(a) == origId) candidates.Add(o);
            }
            if (candidates.Count == 0) { why = "ID текстуры не найден в первых " + ScanBytes + " байтах Sprite"; return null; }

            // все кандидаты сразу (у спрайта ID может храниться в двух местах: m_RD и атлас)
            foreach (var o in candidates) Marshal.WriteInt32(p, o, newId);
            Texture2D now = null;
            try { now = clone.texture; } catch { }
            foreach (var o in candidates) Marshal.WriteInt32(p, o, origId);
            if (now == null || now.Pointer != newTex.Pointer)
            {
                why = "запись ID по смещениям " + string.Join(",", candidates) + " не переключила sprite.texture";
                return null;
            }

            // лишние совпадения (случайные числа, равные ID) отбрасываем:
            // оставляем смещения, без которых sprite.texture не переключается
            var needed = new List<int>(candidates);
            foreach (var o in candidates)
            {
                var rest = needed.FindAll(x => x != o);
                if (rest.Count == 0) continue;
                foreach (var r in rest) Marshal.WriteInt32(p, r, newId);
                Texture2D t = null;
                try { t = clone.texture; } catch { }
                foreach (var r in rest) Marshal.WriteInt32(p, r, origId);
                if (t != null && t.Pointer == newTex.Pointer) needed = rest;
            }
            Engine.Log?.LogInfo("[Textures] ID текстуры в Sprite по смещениям " + string.Join(",", needed));
            return needed;
        }

        private static Sprite FindTemplate(int texW, int texH, Rect rect, Vector2 pivot, float ppu)
        {
            var all = Resources.FindObjectsOfTypeAll(Il2CppType.Of<Sprite>());
            for (int i = 0; i < all.Length; i++)
            {
                var sp = all[i].TryCast<Sprite>();
                if (sp == null) continue;
                try
                {
                    var t = sp.texture;
                    if (t == null || t.width != texW || t.height != texH) continue;
                    if (!Same(sp.rect, rect) || Math.Abs(sp.pixelsPerUnit - ppu) > 0.01f) continue;
                    var r = sp.rect;
                    var pv = sp.pivot;   // в пикселях от угла rect
                    if (Math.Abs(pv.x / r.width - pivot.x) > 0.001f || Math.Abs(pv.y / r.height - pivot.y) > 0.001f) continue;
                    return sp;
                }
                catch { }
            }
            return null;
        }

        private static bool Same(Rect a, Rect b)
        {
            return Math.Abs(a.x - b.x) < 0.5f && Math.Abs(a.y - b.y) < 0.5f &&
                   Math.Abs(a.width - b.width) < 0.5f && Math.Abs(a.height - b.height) < 0.5f;
        }

        // Проверка на телефоне: если есть файл RedModTextures/spritetest, один раз
        // делает спрайт на свою текстуру и пишет итог в status.txt.
        private static bool _tested;
        public static string TestResult;

        public static void SelfTestIfRequested()
        {
            if (_tested) return;
            if (!System.IO.File.Exists(Path.Combine(Engine.Root, "spritetest"))) { _tested = true; return; }

            var all = Resources.FindObjectsOfTypeAll(Il2CppType.Of<Sprite>());
            Sprite template = null;
            for (int i = 0; i < all.Length && template == null; i++)
            {
                var sp = all[i].TryCast<Sprite>();
                try { if (sp != null && sp.texture != null && sp.texture.width <= 4096) template = sp; } catch { }
            }
            if (template == null) return;   // сцена ещё не загрузилась — попробуем позже
            _tested = true;

            try
            {
                var src = template.texture;
                var tex = new Texture2D(src.width, src.height, TextureFormat.RGBA32, false);
                tex.name = "redmod spritetest";
                tex.hideFlags = HideFlags.DontUnloadUnusedAsset;

                var r = template.rect;
                var pv = template.pivot;
                var made = Create(tex, r, new Vector2(pv.x / r.width, pv.y / r.height), template.pixelsPerUnit);
                if (made == null) TestResult = "fail: " + LastError;
                else if (made.texture.Pointer != tex.Pointer) TestResult = "fail: texture не та";
                else if (template.texture.Pointer != src.Pointer) TestResult = "fail: шаблон изменился";
                else if (!Same(made.rect, r)) TestResult = "fail: rect " + made.rect;
                else TestResult = "ok (" + template.name + " " + r.width + "x" + r.height + ")";
            }
            catch (Exception e) { TestResult = "fail: " + e.Message; }

            Engine.Log.LogInfo("[Textures] SpriteFactory тест: " + TestResult);
            Engine.WriteStatus();
        }
    }

    /// <summary>
    /// Проверка при старте: сходится ли раскладка нативного Sprite в этой
    /// сборке игры. Подмена текстур на карте пишет instanceID замены прямо
    /// в память Sprite — после обновления Unity поле может переехать, и тогда
    /// на карте ничего не поменяется. Здесь это ловится заранее и пишется
    /// в status.txt, чтобы приложение показало понятное сообщение.
    ///
    /// Проверка ничего не ломает: пробная запись в спрайт игры откатывается
    /// в том же кадре, а пробная текстура — своя.
    /// </summary>
    internal static class SpriteCheck
    {
        public static string State;   // null — ещё не проверено; ok / fail
        public static string Info;    // пояснение для приложения
        public static List<int> Offsets;

        private const int MaxProbes = 6;
        private static Texture2D _probe;

        public static void RunOnce()
        {
            if (State != null) return;

            var sprites = Candidates();
            if (sprites.Count == 0) return;   // сцена ещё не загрузилась — попробуем позже

            if (_probe == null)
            {
                _probe = new Texture2D(2, 2, TextureFormat.RGBA32, false);
                _probe.name = "redmod spritecheck";
                _probe.hideFlags = HideFlags.DontUnloadUnusedAsset;
            }
            int probeId = _probe.GetInstanceID();

            int ok = 0;
            string firstWhy = null;
            var seen = new List<string>();
            foreach (var sp in sprites)
            {
                Texture2D orig;
                try { orig = sp.texture; } catch { continue; }
                if (orig == null) continue;
                string why;
                List<int> offs;
                try { offs = SpriteFactory.FindTextureOffsets(sp, orig, _probe, orig.GetInstanceID(), probeId, out why); }
                catch (Exception e) { offs = null; why = e.Message; }

                // спрайт игры должен остаться как был
                Texture2D after = null;
                try { after = sp.texture; } catch { }
                if (after == null || after.Pointer != orig.Pointer)
                {
                    offs = null;
                    why = "после проверки спрайт не вернулся к оригиналу";
                }

                if (offs == null) { if (firstWhy == null) firstWhy = why; continue; }
                ok++;
                var key = string.Join(",", offs);
                if (!seen.Contains(key)) seen.Add(key);
                if (Offsets == null) Offsets = offs;
            }

            // Application.unityVersion/version в интеропе вырезаны — сборку
            // узнаём по размерам нативных библиотек: меняются при любом обновлении.
            var unity = LibSize("libunity.so");
            var game = LibSize("libil2cpp.so");
            var prev = LoadLayout();
            var build = "libunity " + unity + ", libil2cpp " + game;

            if (ok > 0)
            {
                State = "ok";
                Info = "смещения " + string.Join(" / ", seen) + "; " + ok + " из " + sprites.Count + " спрайтов; " + build;
                if (prev != null && prev[2] != string.Join(",", Offsets))
                    Info += "; раньше были " + prev[2] + " — раскладка сменилась, найдена заново";
                SaveLayout(unity, game, Offsets);
            }
            else
            {
                State = "fail";
                Info = (firstWhy ?? "неизвестно") + "; " + build;
                if (prev != null && (prev[0] != unity || prev[1] != game))
                    Info += "; игра обновилась: раньше работало на libunity " + prev[0] + ", libil2cpp " + prev[1] + " (смещения " + prev[2] + ")";
                else if (prev != null)
                    Info += (unity == "?" && game == "?" ? "; раньше работало" : "; на этой же сборке раньше работало") +
                            " (смещения " + prev[2] + ")";
            }

            Engine.Log.LogInfo("[Textures] проверка спрайтов: " + State + " — " + Info);
            Engine.WriteStatus();
        }

        // До MaxProbes спрайтов на разных текстурах; сначала те, что на карте (SpriteRenderer).
        private static List<Sprite> Candidates()
        {
            var list = new List<Sprite>();
            var texs = new HashSet<IntPtr>();
            Action<Sprite> add = sp =>
            {
                if (sp == null || list.Count >= MaxProbes) return;
                try
                {
                    var t = sp.texture;
                    if (t == null || sp.m_CachedPtr == IntPtr.Zero || !texs.Add(t.Pointer)) return;
                    list.Add(sp);
                }
                catch { }
            };

            var srs = Resources.FindObjectsOfTypeAll(Il2CppType.Of<SpriteRenderer>());
            for (int i = 0; i < srs.Length && list.Count < MaxProbes; i++)
            {
                var sr = srs[i].TryCast<SpriteRenderer>();
                Sprite sp = null;
                try { sp = sr == null ? null : sr.sprite; } catch { }
                add(sp);
            }
            if (list.Count == 0)
            {
                var all = Resources.FindObjectsOfTypeAll(Il2CppType.Of<Sprite>());
                for (int i = 0; i < all.Length && list.Count < MaxProbes; i++) add(all[i].TryCast<Sprite>());
            }
            return list;
        }

        private static string LayoutFile => Path.Combine(Engine.Root, "sprite_layout.txt");

        // unity<TAB>игра<TAB>смещения — последняя раскладка, на которой проверка прошла
        private static string[] LoadLayout()
        {
            try
            {
                if (!System.IO.File.Exists(LayoutFile)) return null;
                var p = System.IO.File.ReadAllText(LayoutFile, Encoding.UTF8).Trim().Split('\t');
                return p.Length >= 3 ? p : null;
            }
            catch { return null; }
        }

        private static void SaveLayout(string unity, string game, List<int> offs)
        {
            try { System.IO.File.WriteAllText(LayoutFile, unity + "\t" + game + "\t" + string.Join(",", offs), Encoding.UTF8); }
            catch (Exception e) { Engine.Log.LogWarning("[Textures] sprite_layout: " + e.Message); }
        }

        // Размер загруженной библиотеки по /proc/self/maps; "?" если не нашлась.
        private static string LibSize(string lib)
        {
            try
            {
                foreach (var line in System.IO.File.ReadLines("/proc/self/maps"))
                {
                    if (!line.EndsWith("/" + lib)) continue;
                    var path = line.Substring(line.IndexOf('/'));
                    if (System.IO.File.Exists(path)) return new FileInfo(path).Length.ToString();
                }
            }
            catch { }
            return "?";
        }
    }

    public class TextureApplier : MonoBehaviour
    {
        public TextureApplier(IntPtr ptr) : base(ptr) { }

        private float _next;
        private int _swapSeen = -1;
        private int _imagesSeen = -1;

        private void Update()
        {
            if (Time.realtimeSinceStartup < _next) return;
            // первые полторы минуты сканируем часто: игра догружает сцены
            _next = Time.realtimeSinceStartup + (Time.realtimeSinceStartup < 90f ? 2f : 8f);

            try { SpriteCheck.RunOnce(); }
            catch (Exception e)
            {
                SpriteCheck.State = "fail";
                SpriteCheck.Info = "проверка упала: " + e.Message;
                Engine.Log.LogWarning("[Textures] spritecheck: " + e);
                Engine.WriteStatus();
            }

            try { SpriteFactory.SelfTestIfRequested(); }
            catch (Exception e) { Engine.Log.LogWarning("[Textures] spritetest: " + e.Message); }

            try { Engine.KeepReplacementsAlive(); }
            catch (Exception e) { Engine.Log.LogWarning("[Textures] keep: " + e.Message); }

            try { Engine.Scan(); }
            catch (Exception e) { Engine.Log.LogWarning("[Textures] scan: " + e.Message); }

            // спрайты, которые новыми не создаются, патчатся один раз
            try { Engine.RefreshSprites(); }
            catch (Exception e) { Engine.Log.LogWarning("[Textures] sprites: " + e.Message); }

            // перебор Image нужен только если что-то подменяется по ссылке
            if (!Engine.HasSwaps) return;
            try
            {
                int images = Resources.FindObjectsOfTypeAll(Il2CppType.Of<Image>()).Length;
                if (Engine.SwapVersion != _swapSeen || images != _imagesSeen)
                {
                    _swapSeen = Engine.SwapVersion;
                    _imagesSeen = images;
                    Engine.RefreshReferences();
                }
            }
            catch (Exception e) { Engine.Log.LogWarning("[Textures] refs: " + e.Message); }
        }
    }
}
