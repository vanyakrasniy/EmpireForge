// UiInspector — внутриигровой инспектор UI для Our Empire Remake.
//
// Зачем: в игре нельзя открыть редактор сцены, а имена объектов и полей
// в Assembly-CSharp неочевидны. Этот мод позволяет тапнуть по любому
// элементу интерфейса и увидеть:
//   * имя GameObject и путь в иерархии;
//   * компоненты (Text / Image / Button / RectTransform ...);
//   * свойства: текст, размер шрифта, цвет, спрайт, размеры, якоря;
//   * КТО в коде игры ссылается на этот объект (поле GamePlayScr.xxx) —
//     это и есть ответ на вопрос "что патчить";
//   * наиболее похожие имена полей/свойств в Assembly-CSharp.
//
// Управление:
//   * кнопка "UI" слева снизу — включить/выключить режим инспектора;
//   * в режиме инспектора тапните по элементу;
//   * "Parent" — подняться на уровень выше по иерархии;
//   * "Log again" — повторно записать данные в лог BepInEx;
//   * "Exit" — выйти из режима.
//
// Пока режим включён, EventSystem игры отключается, чтобы тап не нажимал
// кнопки игры, а только инспектировал.
//
// Включается/выключается в конфиге загрузчика:
//   BepInEx/config/com.redmod.uiinspector.cfg
//   [General]
//   Enabled = true

using System;
using System.Collections.Generic;
using System.Reflection;
using System.Text;
using BepInEx;
using BepInEx.Logging;
using BepInEx.Unity.IL2CPP;
using Il2CppInterop.Runtime.InteropTypes.Arrays;
using UnityEngine;
using UnityEngine.EventSystems;
using UnityEngine.UI;

namespace UiInspector
{
    [BepInPlugin("com.redmod.uiinspector", "UI Inspector", "1.1.0")]
    public class InspectorPlugin : BasePlugin
    {
        public override void Load()
        {
            bool enabled;
            try
            {
                enabled = Config.Bind("General", "Enabled", true,
                    "Показывать кнопку UI и режим инспектора").Value;
            }
            catch { enabled = true; }

            Log.LogInfo("[UIInspector] loaded, enabled=" + enabled);
            if (!enabled) return;

            try
            {
                Il2CppInterop.Runtime.Injection.ClassInjector
                    .RegisterTypeInIl2Cpp<InspectorOverlay>();
                Log.LogInfo("[UIInspector] ClassInjector OK");
            }
            catch (Exception e) { Log.LogError("[UIInspector] ClassInjector FAILED: " + e); }

            try
            {
                var ui = AddComponent<InspectorOverlay>();
                Log.LogInfo("[UIInspector] overlay added: " + (ui != null));
            }
            catch (Exception e) { Log.LogError("[UIInspector] add failed: " + e); }
        }
    }

    public class InspectorOverlay : MonoBehaviour
    {
        private static readonly ManualLogSource Log =
            BepInEx.Logging.Logger.CreateLogSource("UIInspector");

        private const float BaseW = 1280f;
        private const float BaseH = 620f;
        private const float PanelW = 1000f;
        private const float PanelH = 500f;

        private float _scale = 1f;
        private float _offX, _offY;

        private bool _inspect;
        private bool _esWasEnabled;
        private bool _esCaptured;

        private GameObject _target;
        private readonly List<string> _lines = new List<string>();
        private string _dump = "";

        public InspectorOverlay(IntPtr ptr) : base(ptr) { }

        private void OnGUI()
        {
            try { Draw(); }
            catch (Exception e) { Log.LogError("[UIInspector] ongui: " + e); }
        }

        private void Draw()
        {
            _scale = Mathf.Min(Screen.width / BaseW, Screen.height / BaseH);
            if (_scale <= 0.01f) _scale = 1f;
            _offX = (Screen.width - BaseW * _scale) * 0.5f;
            _offY = (Screen.height - BaseH * _scale) * 0.5f;

            if (Button(R(12f, BaseH - 66f, 112f, 48f), _inspect ? "UI: ON" : "UI"))
                SetInspect(!_inspect);

            if (!_inspect) return;

            GUI.Box(R(0f, 0f, BaseW, 46f), "INSPECT: tap any UI element");
            if (Button(R(BaseW - 140f, 6f, 128f, 34f), "Exit"))
            {
                SetInspect(false);
                return;
            }

            HandleTap();

            if (_target != null) DrawResult();
        }

        // ---------------------------------------------------------------- tap

        private void HandleTap()
        {
            var e = Event.current;
            if (e == null || e.type != EventType.MouseUp) return;

            Vector2 gp = e.mousePosition;

            // не инспектируем тапы по собственным кнопкам/панели
            if (R(12f, BaseH - 66f, 112f, 48f).Contains(gp)) return;
            if (R(BaseW - 140f, 6f, 128f, 34f).Contains(gp)) return;
            if (_target != null && ResultRect().Contains(gp)) return;

            e.Use();
            Vector2 screen = new Vector2(gp.x, Screen.height - gp.y);
            PickAt(screen);
        }

        private void PickAt(Vector2 screen)
        {
            Graphic best = null;
            int bestOrder = int.MinValue;
            float bestArea = float.MaxValue;

            Consider(Graphics<Text>(), screen, ref best, ref bestOrder, ref bestArea);
            Consider(Graphics<Image>(), screen, ref best, ref bestOrder, ref bestArea);
            Consider(Graphics<RawImage>(), screen, ref best, ref bestOrder, ref bestArea);

            if (best == null)
            {
                Log.LogInfo("[UIInspector] nothing at " + screen.x + "," + screen.y);
                return;
            }

            Select(best.gameObject);
        }

        private static Il2CppReferenceArray<UnityEngine.Object> Graphics<T>()
            where T : Graphic
        {
            try
            {
                return UnityEngine.Object.FindObjectsOfType(
                    Il2CppInterop.Runtime.Il2CppType.Of<T>());
            }
            catch
            {
                return null;
            }
        }

        private void Consider(Il2CppReferenceArray<UnityEngine.Object> objects,
            Vector2 screen, ref Graphic best, ref int bestOrder, ref float bestArea)
        {
            if (objects == null) return;

            for (int i = 0; i < objects.Length; i++)
            {
                Graphic g;
                try { g = objects[i].TryCast<Graphic>(); }
                catch { continue; }
                if (g == null) continue;

                try
                {
                    var go = g.gameObject;
                    if (go == null || !go.activeInHierarchy) continue;

                    var rt = g.rectTransform;
                    if (rt == null) continue;

                    Canvas canvas = g.canvas;
                    Camera cam = null;
                    if (canvas != null && canvas.renderMode != RenderMode.ScreenSpaceOverlay)
                        cam = canvas.worldCamera != null ? canvas.worldCamera : Camera.main;

                    var corners = new Il2CppStructArray<Vector3>(4);
                    rt.GetWorldCorners(corners);

                    float minX = float.MaxValue, minY = float.MaxValue;
                    float maxX = float.MinValue, maxY = float.MinValue;
                    for (int c = 0; c < 4; c++)
                    {
                        Vector2 p = RectTransformUtility.WorldToScreenPoint(cam, corners[c]);
                        if (p.x < minX) minX = p.x;
                        if (p.y < minY) minY = p.y;
                        if (p.x > maxX) maxX = p.x;
                        if (p.y > maxY) maxY = p.y;
                    }

                    if (screen.x < minX || screen.x > maxX) continue;
                    if (screen.y < minY || screen.y > maxY) continue;

                    int order = canvas != null ? canvas.sortingOrder : 0;
                    float area = (maxX - minX) * (maxY - minY);

                    if (order > bestOrder || (order == bestOrder && area < bestArea))
                    {
                        best = g;
                        bestOrder = order;
                        bestArea = area;
                    }
                }
                catch { }
            }
        }

        // ------------------------------------------------------------ describe

        private void Select(GameObject go)
        {
            _target = go;
            _lines.Clear();

            try
            {
                Add("NAME: " + go.name);
                Add("path: " + PathOf(go.transform));
                Add("active: " + go.activeInHierarchy + "   layer: " + go.layer);

                var rt = go.GetComponent<RectTransform>();
                if (rt != null)
                {
                    var r = rt.rect;
                    Add("rect: " + Num(r.width) + " x " + Num(r.height)
                        + "   pos: " + Num(rt.anchoredPosition.x) + ", " + Num(rt.anchoredPosition.y));
                    Add("anchors: min " + Num(rt.anchorMin.x) + "," + Num(rt.anchorMin.y)
                        + "  max " + Num(rt.anchorMax.x) + "," + Num(rt.anchorMax.y)
                        + "  pivot " + Num(rt.pivot.x) + "," + Num(rt.pivot.y));
                }

                var comps = go.GetComponents<Component>();
                var names = new StringBuilder();
                for (int i = 0; i < comps.Length; i++)
                {
                    if (comps[i] == null) continue;
                    names.Append(comps[i].GetType().Name).Append("  ");
                }
                Add("components: " + names.ToString().Trim());

                var text = go.GetComponent<Text>();
                if (text != null)
                {
                    Add("TEXT: \"" + Clip(text.text, 70) + "\"");
                    Add("fontSize: " + text.fontSize + "   align: " + text.alignment
                        + "   raycast: " + text.raycastTarget);
                    Add("color: " + Col(text.color));
                }

                var img = go.GetComponent<Image>();
                if (img != null)
                {
                    var sp = img.sprite;
                    Add("IMAGE sprite: " + (sp == null ? "null" : sp.name)
                        + "   type: " + img.type);
                    Add("color: " + Col(img.color) + "   raycast: " + img.raycastTarget);
                    if (sp != null && sp.texture != null)
                    {
                        var t = sp.texture;
                        Add("texture: " + t.name + " " + t.width + "x" + t.height
                            + " fmt=" + t.format + " readable=" + t.isReadable);
                    }
                }

                var raw = go.GetComponent<RawImage>();
                if (raw != null)
                    Add("RAWIMAGE texture: " + (raw.texture == null ? "null" : raw.texture.name));

                var btn = go.GetComponent<Button>();
                if (btn != null)
                    Add("BUTTON interactable: " + btn.interactable);

                Add("----------------------------------------");
                AddReferences(go, comps);
                AddCodeNames(go);
            }
            catch (Exception e)
            {
                Add("error: " + e.Message);
            }

            _dump = "[UIInspector] " + go.name + "\n" + string.Join("\n", _lines.ToArray());
            Log.LogInfo(_dump);
        }

        private void SelectParent()
        {
            if (_target == null) return;
            var tr = _target.transform.parent;
            if (tr == null) return;
            Select(tr.gameObject);
        }

        private string PathOf(Transform tr)
        {
            var chain = new List<string>();
            int guard = 0;
            while (tr != null && guard++ < 16)
            {
                chain.Add(tr.name);
                tr = tr.parent;
            }
            chain.Reverse();
            return string.Join("/", chain.ToArray());
        }

        // ------------------------------------------------ кто ссылается в коде

        // Самый точный ответ: перебрать поля игровых MonoBehaviour и найти
        // те, что указывают на этот GameObject / его компоненты.
        private void AddReferences(GameObject go, Il2CppArrayBase<Component> comps)
        {
            var targets = new List<UnityEngine.Object>();
            targets.Add(go);
            if (go.transform != null) targets.Add(go.transform);
            for (int i = 0; i < comps.Length; i++)
                if (comps[i] != null) targets.Add(comps[i]);

            int found = 0;

            try
            {
                var gameAsm = typeof(GamePlayScr).Assembly;
                var all = UnityEngine.Object.FindObjectsOfType(
                    Il2CppInterop.Runtime.Il2CppType.Of<MonoBehaviour>());
                if (all == null) return;

                for (int i = 0; i < all.Length; i++)
                {
                    MonoBehaviour mb;
                    try { mb = all[i].TryCast<MonoBehaviour>(); }
                    catch { continue; }
                    if (mb == null) continue;

                    Type t;
                    try { t = mb.GetType(); } catch { continue; }
                    if (t == null || t.Assembly != gameAsm) continue;

                    FieldInfo[] fields;
                    try
                    {
                        fields = t.GetFields(BindingFlags.Public | BindingFlags.NonPublic |
                                             BindingFlags.Instance);
                    }
                    catch { continue; }

                    for (int f = 0; f < fields.Length; f++)
                    {
                        if (fields[f].Name.StartsWith("Native")) continue;
                        object value;
                        try { value = fields[f].GetValue(mb); }
                        catch { continue; }
                        if (value == null) continue;

                        var uo = value as UnityEngine.Object;
                        if (uo == null) continue;

                        for (int k = 0; k < targets.Count; k++)
                        {
                            bool eq;
                            try { eq = uo.Equals(targets[k]); }
                            catch { eq = false; }
                            if (!eq) continue;

                            found++;
                            Add("REF: " + t.Name + "." + fields[f].Name
                                + "  (" + fields[f].FieldType.Name + ")");
                            break;
                        }

                        if (found >= 8) return;
                    }
                }

                if (found == 0)
                    Add("REF: прямых ссылок в полях игровых классов нет");
            }
            catch (Exception e)
            {
                Add("REF error: " + e.Message);
            }
        }

        // ------------------------------------------------------- code field map

        private class Member
        {
            public string Type;
            public string Name;
            public string TypeName;
        }

        private static List<Member> _members;

        private static void EnsureMap()
        {
            if (_members != null) return;
            _members = new List<Member>();

            try
            {
                Type[] types;
                try { types = typeof(GamePlayScr).Assembly.GetTypes(); }
                catch (ReflectionTypeLoadException ex) { types = ex.Types; }
                if (types == null) return;

                for (int i = 0; i < types.Length; i++)
                {
                    var t = types[i];
                    if (t == null) continue;
                    try
                    {
                        var props = t.GetProperties(BindingFlags.Public |
                            BindingFlags.NonPublic | BindingFlags.Instance |
                            BindingFlags.Static);
                        for (int j = 0; j < props.Length; j++)
                        {
                            if (props[j].Name.StartsWith("Native")) continue;
                            AddMember(t.Name, props[j].Name, props[j].PropertyType.Name);
                        }

                        var fields = t.GetFields(BindingFlags.Public |
                            BindingFlags.NonPublic | BindingFlags.Instance |
                            BindingFlags.Static);
                        for (int j = 0; j < fields.Length; j++)
                        {
                            if (fields[j].Name.StartsWith("Native")) continue;
                            AddMember(t.Name, fields[j].Name, fields[j].FieldType.Name);
                        }
                    }
                    catch { }
                }
            }
            catch (Exception e)
            {
                Log.LogWarning("[UIInspector] reflection map failed: " + e.Message);
            }
        }

        private static void AddMember(string type, string name, string typeName)
        {
            var m = new Member();
            m.Type = type;
            m.Name = name;
            m.TypeName = typeName;
            _members.Add(m);
        }

        private static readonly HashSet<string> Stop =
            new HashSet<string>(StringComparer.OrdinalIgnoreCase)
        {
            "txt", "text", "img", "image", "btn", "button", "go", "bg",
            "icn", "icon", "mui", "p", "bar", "panel", "root", "obj",
            "img2", "icon2", "lbl", "label"
        };

        private static string[] Tokens(string s)
        {
            var sb = new StringBuilder();
            for (int i = 0; i < s.Length; i++)
            {
                char c = s[i];
                sb.Append(char.IsLetterOrDigit(c) ? char.ToLowerInvariant(c) : ' ');
            }
            var parts = sb.ToString().Split(new char[] { ' ' },
                StringSplitOptions.RemoveEmptyEntries);
            var list = new List<string>();
            for (int i = 0; i < parts.Length; i++)
            {
                if (parts[i].Length < 2) continue;
                if (Stop.Contains(parts[i])) continue;
                list.Add(parts[i]);
            }
            return list.ToArray();
        }

        private static int Score(string[] goTokens, string fieldName)
        {
            if (goTokens.Length == 0) return 0;
            var f = Tokens(fieldName);
            int hit = 0;
            for (int i = 0; i < goTokens.Length; i++)
                for (int j = 0; j < f.Length; j++)
                    if (f[j] == goTokens[i] || f[j].Contains(goTokens[i])) { hit++; break; }

            if (hit == 0) return 0;
            int score = hit * 40 / goTokens.Length;
            if (hit == goTokens.Length) score += 30;
            return score;
        }

        private void AddCodeNames(GameObject go)
        {
            EnsureMap();
            if (_members == null || _members.Count == 0) return;

            var goTokens = Tokens(go.name);
            var pathTokens = Tokens(PathOf(go.transform).Replace('/', ' '));

            var best = new List<Member>();
            var bestScore = new List<int>();

            for (int i = 0; i < _members.Count; i++)
            {
                var m = _members[i];
                int s = Score(goTokens, m.Name);
                int s2 = Score(pathTokens, m.Name);
                if (s2 > s) s = s2;
                if (s <= 0) continue;

                if (m.TypeName == "Text" || m.TypeName == "Image" ||
                    m.TypeName == "Button" || m.TypeName == "GameObject" ||
                    m.TypeName == "Sprite" || m.TypeName == "Transform")
                    s += 15;

                if (s < 40) continue;

                int at = -1;
                for (int k = 0; k < bestScore.Count; k++)
                    if (bestScore[k] < s) { at = k; break; }

                if (at < 0)
                {
                    if (best.Count < 5)
                    {
                        best.Add(m);
                        bestScore.Add(s);
                    }
                    continue;
                }

                best.Insert(at, m);
                bestScore.Insert(at, s);
                if (best.Count > 5)
                {
                    best.RemoveAt(best.Count - 1);
                    bestScore.RemoveAt(bestScore.Count - 1);
                }
            }

            if (best.Count == 0)
            {
                Add("CODE: похожих имён не найдено (объект зовётся \"" + go.name + "\")");
                return;
            }

            for (int i = 0; i < best.Count; i++)
                Add("CODE? " + best[i].Type + "." + best[i].Name
                    + "  (" + best[i].TypeName + ")  score=" + bestScore[i]);
        }

        // -------------------------------------------------------------- render

        private Rect ResultRect()
        {
            return R((BaseW - PanelW) * 0.5f, (BaseH - PanelH) * 0.5f + 20f, PanelW, PanelH);
        }

        private void DrawResult()
        {
            var panel = ResultRect();
            GUI.Box(panel, "UI Inspector — " + _target.name);

            float x = panel.x + S(18f);
            float y = panel.y + S(30f);
            float lineH = S(21f);
            float bottom = panel.yMax - S(58f);

            for (int i = 0; i < _lines.Count && y < bottom; i++)
            {
                GUI.Label(new Rect(x, y, panel.width - S(36f), lineH), _lines[i]);
                y += lineH;
            }

            float by = panel.yMax - S(46f);
            if (Button(new Rect(x, by, S(150f), S(36f)), "Log again"))
                Log.LogInfo(_dump);
            if (Button(new Rect(x + S(160f), by, S(150f), S(36f)), "Parent"))
                SelectParent();
            if (Button(new Rect(x + S(320f), by, S(150f), S(36f)), "Exit"))
                SetInspect(false);
        }

        // -------------------------------------------------------------- helpers

        private void Add(string line) { _lines.Add(line); }

        private static string Num(float v)
        {
            return Math.Round(v, 1).ToString();
        }

        private static string Col(Color c)
        {
            return "RGBA(" + (int)(c.r * 255) + "," + (int)(c.g * 255) + ","
                + (int)(c.b * 255) + "," + (int)(c.a * 255) + ")";
        }

        private static string Clip(string s, int max)
        {
            if (string.IsNullOrEmpty(s)) return "";
            s = s.Replace("\n", "\\n");
            return s.Length <= max ? s : s.Substring(0, max) + "...";
        }

        private void SetInspect(bool on)
        {
            _inspect = on;

            try
            {
                var es = EventSystem.current;
                if (es != null)
                {
                    if (on)
                    {
                        _esWasEnabled = es.enabled;
                        _esCaptured = true;
                        es.enabled = false;
                    }
                    else if (_esCaptured)
                    {
                        es.enabled = _esWasEnabled;
                        _esCaptured = false;
                    }
                }
            }
            catch (Exception e)
            {
                Log.LogWarning("[UIInspector] event system: " + e.Message);
            }

            if (!on)
            {
                _target = null;
                _lines.Clear();
                _dump = "";
            }
            else
            {
                Log.LogInfo("[UIInspector] inspect mode ON");
            }
        }

        private void OnDisable()
        {
            // если компонент выгружают — вернуть управление игре
            if (_inspect) SetInspect(false);
        }

        private float S(float v) { return v * _scale; }

        private Rect R(float x, float y, float w, float h)
        {
            return new Rect(_offX + x * _scale, _offY + y * _scale, w * _scale, h * _scale);
        }

        // GUI.Button в этой сборке вырезан — рисуем Box и ловим тап.
        private bool Button(Rect rect, string text)
        {
            GUI.Box(rect, text);
            var e = Event.current;
            if (e == null) return false;
            if (e.type == EventType.MouseUp && rect.Contains(e.mousePosition))
            {
                e.Use();
                return true;
            }
            return false;
        }
    }
}
