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
//      Material._MainTex, а для SpriteRenderer — блок свойств с _MainTex
//      (нативный SetPropertyBlock), ставится заново раз в секунду.
//
// Итог пишется в BepInEx/plugins/RedModTextures/status.txt — приложение
// показывает его в окне текстур-пака.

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
    [BepInPlugin("com.redmod.textures", "RedMod Texture Packs", "1.0.4")]
    public class TexturesPlugin : BasePlugin
    {
        public override void Load()
        {
            try
            {
                Engine.Init(Log);
            }
            catch (Exception e) { Log.LogError("[Textures] init: " + e); return; }

            if (Engine.Count == 0)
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

        // SpriteRenderer берёт текстуру прямо из спрайта, подмена ссылки до него
        // не доходит, а Sprite.Create и Renderer.SetPropertyBlock из сборки вырезаны.
        // Нативный вызов SetPropertyBlock в движке остался: через него кладём
        // рендереру блок свойств с _MainTex = замена. UV спрайта не меняются,
        // поэтому замена атласа должна повторять раскладку оригинала.
        private delegate void SetPropertyBlockFn(IntPtr self, IntPtr block);
        private static SetPropertyBlockFn _setBlock;
        private static bool _setBlockBroken;
        // замена -> блок с её _MainTex (держим ссылки, чтобы GC не собрал)
        private static readonly Dictionary<IntPtr, MaterialPropertyBlock> Blocks = new Dictionary<IntPtr, MaterialPropertyBlock>();
        private static MaterialPropertyBlock _emptyBlock;
        // рендереры, которым мы поставили блок
        private static readonly HashSet<IntPtr> Blocked = new HashSet<IntPtr>();

        private static bool ResolveSetBlock()
        {
            if (_setBlock != null) return true;
            if (_setBlockBroken) return false;
            try
            {
                _setBlock = IL2CPP.ResolveICall<SetPropertyBlockFn>("UnityEngine.Renderer::Internal_SetPropertyBlock_Injected");
                _emptyBlock = new MaterialPropertyBlock();
                return true;
            }
            catch (Exception ex)
            {
                _setBlockBroken = true;
                SpriteStatus = "icall: " + ex.Message;
                Log.LogWarning("[Textures] SetPropertyBlock недоступен: " + ex.Message);
                WriteStatus();
                return false;
            }
        }

        private static void SetBlock(SpriteRenderer sr, MaterialPropertyBlock b)
        {
            _setBlock(sr.m_CachedPtr, MaterialPropertyBlock.BindingsMarshaller.ConvertToNative(b));
        }

        /// Ставит блок с заменой всем SpriteRenderer на подменённых текстурах,
        /// снимает с тех, чей спрайт сменился на другой. Возвращает число рендереров с заменой.
        public static int RefreshSprites()
        {
            if (Swap.Count == 0 || !ResolveSetBlock()) return 0;
            int n = 0;
            var all = Resources.FindObjectsOfTypeAll(Il2CppType.Of<SpriteRenderer>());
            for (int i = 0; i < all.Length; i++)
            {
                var sr = all[i].TryCast<SpriteRenderer>();
                if (sr == null) continue;
                try
                {
                    var key = sr.Pointer;
                    Texture2D r = null;
                    var sp = sr.sprite;
                    var tex = sp == null ? null : sp.texture;
                    if (tex == null || !Swap.TryGetValue(tex.Pointer, out r) || !Alive(r))
                    {
                        if (Blocked.Remove(key)) SetBlock(sr, _emptyBlock);
                        continue;
                    }

                    MaterialPropertyBlock b;
                    if (!Blocks.TryGetValue(r.Pointer, out b))
                    {
                        b = new MaterialPropertyBlock();
                        b.SetTexture("_MainTex", r);
                        Blocks[r.Pointer] = b;
                    }
                    // ставим каждый проход: игра могла сбросить блок сама
                    SetBlock(sr, b);
                    Blocked.Add(key);
                    n++;
                }
                catch (Exception ex)
                {
                    _setBlockBroken = true;
                    SpriteStatus = "fail: " + ex.Message;
                    Log.LogWarning("[Textures] SetPropertyBlock: " + ex);
                    WriteStatus();
                    return n;
                }
            }
            var st = "mpb " + n;
            if (st != SpriteStatus)
            {
                if (SpriteStatus == null || n > 0) Log.LogInfo("[Textures] SpriteRenderer с заменой: " + n);
                SpriteStatus = st;
                WriteStatus();
            }
            return n;
        }

        public static void WriteStatus()
        {
            try
            {
                var sb = new StringBuilder();
                sb.Append("# ").Append(DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss"))
                  .Append("\timagePatch=").Append(ImagePatched ? "ok" : "no")
                  .Append("\tsprites=").Append(SpriteStatus ?? "-").Append('\n');
                foreach (var e in Entries.Values)
                    sb.Append(e.Name).Append('\t').Append(e.Result ?? "pending").Append('\n');
                System.IO.File.WriteAllText(Path.Combine(Root, "status.txt"), sb.ToString(), Encoding.UTF8);
            }
            catch (Exception ex) { Log.LogWarning("[Textures] status: " + ex.Message); }
        }
    }

    public class TextureApplier : MonoBehaviour
    {
        public TextureApplier(IntPtr ptr) : base(ptr) { }

        private float _next;
        private float _nextSprites;
        private int _swapSeen = -1;
        private int _imagesSeen = -1;

        private void Update()
        {
            // спрайты юнитов игра ставит заново при спавне/смене владельца —
            // проверяем каждую секунду, чтобы старый флаг не висел долго
            if (Engine.HasSwaps && Time.realtimeSinceStartup >= _nextSprites)
            {
                _nextSprites = Time.realtimeSinceStartup + 1f;
                try { Engine.RefreshSprites(); }
                catch (Exception e) { Engine.Log.LogWarning("[Textures] sprites: " + e.Message); }
            }

            if (Time.realtimeSinceStartup < _next) return;
            // первые полторы минуты сканируем часто: игра догружает сцены
            _next = Time.realtimeSinceStartup + (Time.realtimeSinceStartup < 90f ? 2f : 8f);

            try { Engine.KeepReplacementsAlive(); }
            catch (Exception e) { Engine.Log.LogWarning("[Textures] keep: " + e.Message); }

            try { Engine.Scan(); }
            catch (Exception e) { Engine.Log.LogWarning("[Textures] scan: " + e.Message); }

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
