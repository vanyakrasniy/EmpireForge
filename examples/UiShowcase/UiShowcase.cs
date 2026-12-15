// UiShowcase — мод с интерфейсом на RedUI (EmpireForge)
// Плавающая кнопка открывает окно с вкладками. Всё, что ниже ModPanel,
// — библиотека RedUI: её можно не трогать. Справка: docs/MODDING.md, раздел 11.
using System;
using System.Collections.Generic;
using BepInEx;
using BepInEx.Unity.IL2CPP;
using UnityEngine;
using RedModUI;

namespace UiShowcase
{
    [BepInPlugin("com.redmod.UiShowcase", "UiShowcase", "1.0.0")]
    public class ModEntry : BasePlugin
    {
        public override void Load()
        {
            Log.LogInfo("[UiShowcase] loaded");

            // Тапы по окну мода не нажимают кнопки игры и не двигают карту.
            RedUI.InstallInputBlock("com.redmod.UiShowcase.input");

            try
            {
                Il2CppInterop.Runtime.Injection.ClassInjector.RegisterTypeInIl2Cpp<ModPanel>();
                AddComponent<ModPanel>();
            }
            catch (Exception e) { Log.LogError("[UiShowcase] inject: " + e); }
        }
    }

    public class ModPanel : MonoBehaviour
    {
        // Обязателен для инжектированных типов.
        public ModPanel(IntPtr ptr) : base(ptr) { }

        private Vector2 _fab = new Vector2(60f, 600f);
        private readonly WindowState _win = new WindowState("UiShowcase", 300f, 70f, 620f, 560f);
        private readonly ScrollState _scroll = new ScrollState();
        private int _tab;

        // Состояние виджетов
        private bool _god;
        private bool _check = true;
        private float _speed = 1f;
        private int _amount = 1000;
        private int _mode;
        private int _theme;
        private string _name = "";
        private readonly List<float> _history = new List<float>();
        private float _nextSample;

        private static readonly string[] Tabs = { "Основное", "Список", "График", "Вид" };
        private static readonly string[] Modes = { "Мир", "Война", "Хаос" };
        private static readonly string[] Themes = { "Тёмная", "Империя", "Светлая" };

        private void Start()
        {
            _win.Open = false;
            RedUI.T = Theme.Dark();
        }

        private void Update()
        {
            // Данные для графика: раз в секунду.
            if (Time.unscaledTime >= _nextSample)
            {
                _nextSample = Time.unscaledTime + 1f;
                _history.Add(_amount + (float)Math.Sin(Time.unscaledTime * 0.7f) * 300f);
                if (_history.Count > 40) _history.RemoveAt(0);
            }
        }

        private void OnGUI()
        {
            RedUI.Begin();

            if (RedUI.FloatingButton(ref _fab, "MOD"))
                _win.Open = !_win.Open;

            if (RedUI.Window(_win))
            {
                var c = _win.Content;
                _tab = RedUI.Tabs(new Rect(c.x, c.y, c.width, 40f), _tab, Tabs);
                var body = new Rect(c.x, c.y + 52f, c.width, c.height - 52f);

                switch (_tab)
                {
                    case 0: DrawMain(body); break;
                    case 1: DrawList(body); break;
                    case 2: DrawChart(body); break;
                    case 3: DrawLook(body); break;
                }
            }

            RedUI.End();
        }

        private void DrawMain(Rect area)
        {
            var L = new UILayout(area, 10f);

            _god = RedUI.Switch(L.Next(40f), "Бессмертие", _god);
            _check = RedUI.Checkbox(L.Next(36f), "Показывать уведомления", _check);
            _speed = RedUI.Slider(L.Next(52f), _speed, 0.5f, 5f, "Скорость игры", "0.0x");

            var row = L.RowWeighted(44f, 2f, 1f);
            _amount = RedUI.Stepper(row[0], _amount, 100, 0, 1000000);
            _mode = RedUI.Dropdown(row[1], _mode, Modes);

            _name = RedUI.TextField(L.Next(44f), _name, "Название страны…");

            var btns = L.Row(48f, 3);
            if (RedUI.Button(btns[0], "Применить", ButtonKind.Primary))
            {
                if (_check) RedUI.Toast("Применено: " + RedUI.Num(_amount) + ", режим " + Modes[_mode]);
            }
            if (RedUI.Button(btns[1], "Сброс", ButtonKind.Danger))
            {
                RedUI.Confirm("Сбросить?", "Все значения вернутся к начальным.", () =>
                {
                    _amount = 1000; _speed = 1f; _god = false; _name = "";
                    RedUI.Toast("Сброшено", RedUI.T.Danger);
                });
            }
            if (RedUI.Button(btns[2], "Инфо", ButtonKind.Ghost))
                RedUI.ShowDialog("О моде", "Сделано на RedUI. Окно можно таскать за заголовок, сворачивать и закрывать.", new[] { "Понятно" });

            RedUI.Progress(L.Next(26f), _amount / 1000000f, RedUI.Num(_amount) + " / 1M");
        }

        private void DrawList(Rect area)
        {
            const int count = 60;
            const float rowH = 48f;
            var content = RedUI.BeginScroll(_scroll, area, count * (rowH + 6f));
            for (int i = 0; i < count; i++)
            {
                var r = new Rect(content.x, content.y + i * (rowH + 6f), content.width, rowH);
                RedUI.RoundRect(r, RedUI.T.Radius, RedUI.T.PanelAlt);
                RedUI.Text(new Rect(r.x + 14f, r.y, r.width - 140f, r.height), "Страна #" + (i + 1));
                if (RedUI.Button(new Rect(r.xMax - 116f, r.y + 6f, 110f, r.height - 12f), "Выбрать"))
                    RedUI.Toast("Выбрана страна #" + (i + 1));
            }
            RedUI.EndScroll(_scroll);
        }

        private void DrawChart(Rect area)
        {
            var L = new UILayout(area, 10f);
            RedUI.KeyValue(L.Next(28f), "Текущее значение", RedUI.Num(_amount), RedUI.T.Accent);
            RedUI.LineChart(L.Next(200f), _history);
            RedUI.BarChart(L.Next(area.height - 260f),
                new float[] { 5, 8, 3, 9, 6 }, new[] { "Пн", "Вт", "Ср", "Чт", "Пт" }, RedUI.T.Success);
        }

        private void DrawLook(Rect area)
        {
            var L = new UILayout(area, 12f);
            RedUI.Hint(L.Next(24f), "Тема оформления");
            int t = RedUI.Segmented(L.Next(44f), _theme, Themes);
            if (t != _theme)
            {
                _theme = t;
                RedUI.T = t == 1 ? Theme.Empire() : t == 2 ? Theme.Light() : Theme.Dark();
            }
            RedUI.Hint(L.Next(24f), "Размер интерфейса");
            RedUI.UserScale = RedUI.Slider(L.Next(36f), RedUI.UserScale, 0.7f, 1.5f);
            if (RedUI.Button(L.Next(44f), "Шрифт игры"))
                RedUI.Toast(RedUI.UseGameFont() ? "Шрифт игры включён" : "Шрифт не найден", null);

            float x = area.x;
            x += RedUI.Badge(new Vector2(x, L.Y), "NEW", RedUI.T.Danger) + 8f;
            x += RedUI.Badge(new Vector2(x, L.Y), "v1.0", RedUI.T.Button) + 8f;
            RedUI.Badge(new Vector2(x, L.Y), "OK", RedUI.T.Success);
        }
    }
}

// ============================================================================
// RedUI 1.0 — UI-фреймворк для модов Our Empire Remake (EmpireForge)
//
// Как подключить:
//   1. Этот блок лежит В КОНЦЕ файла мода (после последней "}").
//   2. В начале файла: using RedModUI;
//   3. В OnGUI своего MonoBehaviour:
//          RedUI.Begin();
//          ... виджеты ...
//          RedUI.End();
//
// В этой сборке Unity из IMGUI вырезаны GUI.Button, GUILayout, GUI.DrawTexture,
// GUI.BeginGroup и сеттеры GUIStyle. RedUI собран только из того, что осталось:
// GUI.Label/Box(GUIContent, GUIStyle), GUI.matrix, GUI.color, Texture2D.SetPixel,
// GUIStyle.GetPreferredSize, TouchScreenKeyboard.
//
// Координаты — виртуальные: высота экрана ~720 единиц при Begin() по умолчанию,
// ширина RedUI.W зависит от пропорций экрана. Текст масштабируется вместе с UI.
// ============================================================================
namespace RedModUI
{
    using System;
    using System.Collections.Generic;
    using UnityEngine;
    using UnityEngine.EventSystems;

    public enum Align { Left, Center, Right }

    // Математика без interop: каждый вызов Mathf в IL2CPP идёт через il2cpp_runtime_invoke.
    internal static class Mx
    {
        public static float Min(float a, float b) { return a < b ? a : b; }
        public static float Max(float a, float b) { return a > b ? a : b; }
        public static int Max(int a, int b) { return a > b ? a : b; }
        public static float Abs(float a) { return a < 0f ? -a : a; }
        public static float Clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
        public static int Clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
        public static float Clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
        public static float Exp(float v) { return (float)Math.Exp(v); }
        public static float Sqrt(float v) { return (float)Math.Sqrt(v); }
        public static float Sin(float v) { return (float)Math.Sin(v); }
        public static float Cos(float v) { return (float)Math.Cos(v); }
        public static float Atan2(float y, float x) { return (float)Math.Atan2(y, x); }
        public static float Floor(float v) { return (float)Math.Floor(v); }
        public static int RoundToInt(float v) { return (int)Math.Round(v, MidpointRounding.AwayFromZero); }
        public static Color Lerp(Color a, Color b, float t)
        {
            t = Clamp01(t);
            return new Color(a.r + (b.r - a.r) * t, a.g + (b.g - a.g) * t, a.b + (b.b - a.b) * t, a.a + (b.a - a.a) * t);
        }
    }

    public enum ButtonKind { Primary, Secondary, Danger, Success, Ghost }

    /// <summary>Цвета и размеры. Свою тему: var t = Theme.Dark(); t.Accent = ...; RedUI.T = t;</summary>
    public class Theme
    {
        public Color Overlay = new Color(0f, 0f, 0f, 0.55f);
        public Color Panel = RedUI.Hex("1C202BF0");
        public Color PanelAlt = RedUI.Hex("252A38");
        public Color Header = RedUI.Hex("2A3042");
        public Color Border = RedUI.Hex("3A4258");
        public Color Text = RedUI.Hex("ECEEF4");
        public Color TextDim = RedUI.Hex("9AA1B5");
        public Color Accent = RedUI.Hex("D9A441");
        public Color AccentText = RedUI.Hex("1B1508");
        public Color Button = RedUI.Hex("353C52");
        public Color ButtonText = RedUI.Hex("ECEEF4");
        public Color Danger = RedUI.Hex("C8483E");
        public Color Success = RedUI.Hex("4DAA68");
        public Color Warning = RedUI.Hex("E0A030");
        public Color Track = RedUI.Hex("141720");
        public Color Shadow = new Color(0f, 0f, 0f, 0.30f);
        public float Radius = 10f;
        public float FontSize = 18f;
        public float SmallFont = 14f;
        public float TitleFont = 22f;
        public float Padding = 14f;
        public float HeaderHeight = 46f;

        public static Theme Dark() { return new Theme(); }

        public static Theme Light()
        {
            var t = new Theme();
            t.Panel = RedUI.Hex("F4F1EAF5"); t.PanelAlt = RedUI.Hex("E6E1D6"); t.Header = RedUI.Hex("DED6C6");
            t.Border = RedUI.Hex("C4B9A4"); t.Text = RedUI.Hex("2A2418"); t.TextDim = RedUI.Hex("776C5A");
            t.Accent = RedUI.Hex("A8322A"); t.AccentText = RedUI.Hex("FFFFFF");
            t.Button = RedUI.Hex("D2C8B4"); t.ButtonText = RedUI.Hex("2A2418"); t.Track = RedUI.Hex("CFC6B3");
            t.Shadow = new Color(0f, 0f, 0f, 0.18f);
            return t;
        }

        /// <summary>Красно-золотая «имперская» тема под стиль игры.</summary>
        public static Theme Empire()
        {
            var t = new Theme();
            t.Panel = RedUI.Hex("2A1414F0"); t.PanelAlt = RedUI.Hex("3A1C1C"); t.Header = RedUI.Hex("5A1F1C");
            t.Border = RedUI.Hex("8C6A2E"); t.Text = RedUI.Hex("F6EBD2"); t.TextDim = RedUI.Hex("C9B48C");
            t.Accent = RedUI.Hex("E8B84A"); t.AccentText = RedUI.Hex("2A1608");
            t.Button = RedUI.Hex("6A2A24"); t.ButtonText = RedUI.Hex("F6EBD2"); t.Track = RedUI.Hex("1C0C0C");
            t.Radius = 6f;
            return t;
        }
    }

    /// <summary>Окно: перетаскивается за заголовок, сворачивается, закрывается.</summary>
    public class WindowState
    {
        public Rect Rect;
        public string Title;
        public bool Open = true;
        public bool Collapsed;
        public bool Draggable = true;
        public bool Closable = true;
        public bool Collapsible = true;
        /// <summary>Область для содержимого. Заполняется в RedUI.Window().</summary>
        public Rect Content;
        internal Vector2 DragOffset;

        public WindowState(string title, float x, float y, float w, float h)
        {
            Title = title;
            Rect = new Rect(x, y, w, h);
        }
    }

    /// <summary>Состояние прокрутки. Хранить в поле компонента.</summary>
    public class ScrollState
    {
        public float Y;
        internal float Velocity;
        internal float ContentHeight;
        internal Rect View;
        internal float PressY;
        internal int Id;
    }

    /// <summary>Простая вертикальная раскладка: r = L.Next(40); cols = L.Row(40, 3).</summary>
    public class UILayout
    {
        public float X, Y, W, Gap;
        private readonly float _top;

        public UILayout(Rect area, float gap = 10f)
        {
            X = area.x; Y = area.y; W = area.width; Gap = gap; _top = area.y;
        }

        public Rect Next(float h)
        {
            var r = new Rect(X, Y, W, h);
            Y += h + Gap;
            return r;
        }

        /// <summary>Строка из n колонок одинаковой ширины.</summary>
        public Rect[] Row(float h, int n)
        {
            if (n < 1) n = 1;
            var res = new Rect[n];
            float cw = (W - Gap * (n - 1)) / n;
            for (int i = 0; i < n; i++) res[i] = new Rect(X + i * (cw + Gap), Y, cw, h);
            Y += h + Gap;
            return res;
        }

        /// <summary>Строка с весами колонок: Row(40, 2, 1) — левая вдвое шире.</summary>
        public Rect[] RowWeighted(float h, params float[] weights)
        {
            float sum = 0f;
            foreach (var w in weights) sum += w;
            var res = new Rect[weights.Length];
            float free = W - Gap * (weights.Length - 1);
            float x = X;
            for (int i = 0; i < weights.Length; i++)
            {
                float cw = free * weights[i] / sum;
                res[i] = new Rect(x, Y, cw, h);
                x += cw + Gap;
            }
            Y += h + Gap;
            return res;
        }

        public void Space(float h) { Y += h; }

        /// <summary>Сколько уже занято по высоте (для ScrollState: высота контента).</summary>
        public float Used { get { return Y - _top; } }
    }

    public static class RedUI
    {
        // ------------------------------------------------------------------
        // Настройки
        // ------------------------------------------------------------------
        public static Theme T = new Theme();

        /// <summary>Дополнительный множитель размера всего UI (настройка «размер интерфейса»).</summary>
        public static float UserScale = 1f;

        /// <summary>Пока палец нажат на элементе RedUI, EventSystem игры выключается.</summary>
        public static bool BlockGameInput = true;

        public static readonly BepInEx.Logging.ManualLogSource Log =
            BepInEx.Logging.Logger.CreateLogSource("RedUI");

        // ------------------------------------------------------------------
        // Состояние
        // ------------------------------------------------------------------
        /// <summary>Ширина экрана в виртуальных единицах.</summary>
        public static float W { get; private set; } = 1280f;
        /// <summary>Высота экрана в виртуальных единицах.</summary>
        public static float H { get; private set; } = 720f;
        /// <summary>Пикселей на одну виртуальную единицу.</summary>
        public static float Scale { get; private set; } = 1f;
        /// <summary>Позиция пальца/мыши в виртуальных координатах.</summary>
        public static Vector2 Pointer { get { return _ptr; } }
        public static bool PointerDown { get { return _down; } }
        /// <summary>true в проходе Repaint (только тогда рисуем).</summary>
        public static bool IsRepaint { get { return _evt == EventType.Repaint; } }
        /// <summary>Открыт диалог или выпадающий список.</summary>
        public static bool ModalOpen { get { return _dialogs.Count > 0 || _ddOpen != 0; } }

        private static EventType _evt = EventType.Ignore;
        private static bool _pressEvt, _releaseEvt, _down, _pressOnUI;
        private static Vector2 _ptr, _pressPos;
        private static int _id, _active, _layer, _capture, _frame = -1;
        private static float _dt, _now;
        private static Matrix4x4 _base = Matrix4x4.identity;
        private static Rect _clip;
        private static bool _clipOn;

        private static List<Rect> _blockNow = new List<Rect>();
        private static List<Rect> _blockPrev = new List<Rect>();
        private static readonly Dictionary<int, float> _anim = new Dictionary<int, float>();
        private static readonly Dictionary<int, float> _holdStart = new Dictionary<int, float>();

        // ------------------------------------------------------------------
        // Кадр
        // ------------------------------------------------------------------

        /// <summary>
        /// Начало UI в OnGUI. baseW/baseH — «эталонный» экран: UI вписывается
        /// в него по меньшей стороне; на широких экранах растёт W.
        /// </summary>
        public static void Begin(float baseW = 1280f, float baseH = 720f)
        {
            var e = Event.current;
            _evt = e != null ? e.type : EventType.Ignore;
            _now = Time.unscaledTime;

            float sw = Screen.width, sh = Screen.height;
            float s = Mx.Min(sw / baseW, sh / baseH) * Mx.Max(0.3f, UserScale);
            if (s <= 0.01f) s = 1f;
            Scale = s;
            W = sw / s;
            H = sh / s;
            _base = Matrix4x4.TRS(Vector3.zero, Quaternion.identity, new Vector3(s, s, 1f));
            GUI.matrix = _base;
            GUI.color = Color.white;

            int f = Time.frameCount;
            if (f != _frame)
            {
                _frame = f;
                _dt = Mx.Min(Time.unscaledDeltaTime, 0.1f);
                EnsureAssets();
                _down = Input.touchCount > 0 || Input.GetMouseButton(0);
                if (!_down && _active > 0 && !_releaseEvt) _active = 0;
            }

            _ptr = ReadPointer();
            _pressEvt = _evt == EventType.MouseDown;
            _releaseEvt = _evt == EventType.MouseUp;
            if (_pressEvt)
            {
                _down = true;
                _pressPos = _ptr;
                _pressOnUI = ModalOpen || HitAny(_blockPrev, _ptr);
            }

            _id = 0;
            _layer = 0;
            _clipOn = false;
            _capture = ModalOpen ? 1 : 0;
            if (_evt == EventType.Repaint) _blockNow.Clear();
        }

        /// <summary>Конец UI: рисует всплывающие списки, диалоги, уведомления.</summary>
        public static void End()
        {
            _layer = 1;
            DrawDropdownPopup();
            DrawDialog();
            DrawToasts();
            _layer = 0;

            if (_pressEvt && _kbId != 0 && !_kbHit) Unfocus();
            _kbHit = false;

            if (_releaseEvt)
            {
                _active = 0;
                _down = false;
            }
            else if (_pressEvt && _active == 0)
            {
                _active = -1; // нажали мимо элементов
            }

            if (_evt == EventType.Repaint)
            {
                var t = _blockPrev; _blockPrev = _blockNow; _blockNow = t;
                UpdateGameInput();
            }

            GUI.matrix = Matrix4x4.identity;
            GUI.color = Color.white;
            GUI.contentColor = Color.white;
            GUI.backgroundColor = Color.white;
        }

        /// <summary>Палец сейчас над интерфейсом RedUI (по данным прошлого кадра).</summary>
        public static bool IsPointerOverUI()
        {
            return ModalOpen || HitAny(_blockPrev, ReadPointer());
        }

        /// <summary>Пометить область как «интерфейс мода»: нажатия в ней не уходят в игру.</summary>
        public static void BlockArea(Rect r)
        {
            if (_evt == EventType.Repaint) _blockNow.Add(r);
        }

        private static Vector2 ReadPointer()
        {
            Vector2 p;
            if (Input.touchCount > 0) p = Input.GetTouch(0).position;
            else
            {
                var m = Input.mousePosition;
                p = new Vector2(m.x, m.y);
            }
            return new Vector2(p.x / Scale, (Screen.height - p.y) / Scale);
        }

        private static bool HitAny(List<Rect> list, Vector2 p)
        {
            for (int i = 0; i < list.Count; i++)
                if (list[i].Contains(p)) return true;
            return false;
        }

        // ------------------------------------------------------------------
        // Ввод
        // ------------------------------------------------------------------

        public struct Hit
        {
            public bool Inside;   // палец над элементом и ввод разрешён
            public bool Held;     // элемент сейчас зажат
            public bool Pressed;  // нажатие началось в этом событии
            public bool Clicked;  // отпустили над элементом
            public bool Active;   // элемент захватил палец (тянем)
        }

        /// <summary>Следующий ID элемента. Нужен для своих виджетов.</summary>
        public static int NextId() { return ++_id; }

        /// <summary>Обработка нажатий для своего виджета.</summary>
        public static Hit Interact(int id, Rect r, bool enabled = true)
        {
            var h = new Hit();
            bool allowed = enabled && _layer >= _capture;
            if (_clipOn && !_clip.Contains(_ptr)) allowed = false;
            if (allowed) BlockArea(r);

            h.Inside = allowed && r.Contains(_ptr);

            if (_pressEvt && h.Inside && _active <= 0)
            {
                _active = id;
                h.Pressed = true;
                _holdStart[id] = _now;
                UseEvent();
            }

            if (_releaseEvt && h.Inside && (_active == id || _active == 0))
            {
                h.Clicked = true;
                UseEvent();
            }

            h.Active = _active == id;
            h.Held = h.Active && h.Inside && _down;
            return h;
        }

        private static void UseEvent()
        {
            var e = Event.current;
            if (e != null) e.Use();
        }

        // ------------------------------------------------------------------
        // Анимации
        // ------------------------------------------------------------------

        /// <summary>Плавно ведёт значение с ключом key к target. speed ~ 8–25.</summary>
        public static float Anim(int key, float target, float speed = 14f)
        {
            float v;
            if (!_anim.TryGetValue(key, out v)) { _anim[key] = target; return target; }
            if (_evt == EventType.Repaint)
            {
                v += (target - v) * (1f - Mx.Exp(-speed * _dt));
                if (Mx.Abs(target - v) < 0.0005f) v = target;
                _anim[key] = v;
            }
            return v;
        }

        public static float Anim(string key, float target, float speed = 14f)
        {
            return Anim(key.GetHashCode() ^ 0x5A5A5A, target, speed);
        }

        // ------------------------------------------------------------------
        // Цвета
        // ------------------------------------------------------------------

        /// <summary>"RRGGBB" или "RRGGBBAA", можно с #.</summary>
        public static Color Hex(string hex)
        {
            if (string.IsNullOrEmpty(hex)) return Color.white;
            if (hex[0] == '#') hex = hex.Substring(1);
            try
            {
                float r = Convert.ToInt32(hex.Substring(0, 2), 16) / 255f;
                float g = Convert.ToInt32(hex.Substring(2, 2), 16) / 255f;
                float b = Convert.ToInt32(hex.Substring(4, 2), 16) / 255f;
                float a = hex.Length >= 8 ? Convert.ToInt32(hex.Substring(6, 2), 16) / 255f : 1f;
                return new Color(r, g, b, a);
            }
            catch { return new Color(1f, 0f, 1f, 1f); }
        }

        public static Color Alpha(Color c, float a) { return new Color(c.r, c.g, c.b, c.a * a); }

        public static Color Shade(Color c, float k)
        {
            if (k >= 0f) return new Color(c.r + (1f - c.r) * k, c.g + (1f - c.g) * k, c.b + (1f - c.b) * k, c.a);
            k = -k;
            return new Color(c.r * (1f - k), c.g * (1f - k), c.b * (1f - k), c.a);
        }

        private static Color KindColor(ButtonKind k)
        {
            switch (k)
            {
                case ButtonKind.Primary: return T.Accent;
                case ButtonKind.Danger: return T.Danger;
                case ButtonKind.Success: return T.Success;
                case ButtonKind.Ghost: return Color.clear;
                default: return T.Button;
            }
        }

        private static Color KindText(ButtonKind k)
        {
            switch (k)
            {
                case ButtonKind.Primary: return T.AccentText;
                case ButtonKind.Danger:
                case ButtonKind.Success: return Color.white;
                case ButtonKind.Ghost: return T.Accent;
                default: return T.ButtonText;
            }
        }

        // ------------------------------------------------------------------
        // Текстуры (белые, цвет задаётся при рисовании)
        // ------------------------------------------------------------------
        private const int CornerSize = 64;
        private static Texture2D _cTL, _cTR, _cBL, _cBR, _circle, _ring, _fade;
        private static GUIContent _img;
        private static GUIStyle _imgStyle;

        private static void EnsureAssets()
        {
            if (_img == null) _img = new GUIContent("", null, "");
            if (_imgStyle == null) _imgStyle = new GUIStyle();
            if (_cTL == null)
            {
                int n = CornerSize;
                _cTL = MakeTex(n, n, (x, y) => Disk(x, y, n, n, n));
                _cTR = MakeTex(n, n, (x, y) => Disk(x, y, 0, n, n));
                _cBL = MakeTex(n, n, (x, y) => Disk(x, y, n, 0, n));
                _cBR = MakeTex(n, n, (x, y) => Disk(x, y, 0, 0, n));
            }
            if (_circle == null)
                _circle = MakeTex(128, 128, (x, y) => Disk(x, y, 64, 64, 64));
            if (_ring == null)
                _ring = MakeTex(128, 128, (x, y) =>
                    Mx.Min(Disk(x, y, 64, 64, 64), 1f - Disk(x, y, 64, 64, 52)));
            if (_fade == null)
                _fade = MakeTex(2, 256, (x, y) => y / 255f);
            InitText();
        }

        // Покрытие пикселя (x,y в GUI-координатах, y вниз) кругом с центром (cx,cy).
        private static float Disk(int x, int y, float cx, float cy, float r)
        {
            float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
            float d = Mx.Sqrt(dx * dx + dy * dy);
            return Mx.Clamp01(r - d + 0.5f);
        }

        /// <summary>Создать белую текстуру с альфой a(x, y); y=0 — верх.</summary>
        public static Texture2D MakeTex(int w, int h, Func<int, int, float> a)
        {
            var t = new Texture2D(w, h, TextureFormat.RGBA32, false);
            t.hideFlags = HideFlags.HideAndDontSave;
            t.filterMode = FilterMode.Bilinear;
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++)
                    t.SetPixel(x, h - 1 - y, new Color(1f, 1f, 1f, a(x, y)));
            t.Apply();
            return t;
        }

        /// <summary>Текстура из своих пикселей (y=0 — верх). Для иконок, сгенерированных в приложении.</summary>
        public static Texture2D MakeTex(int w, int h, Color32[] pixels)
        {
            var t = new Texture2D(w, h, TextureFormat.RGBA32, false);
            t.hideFlags = HideFlags.HideAndDontSave;
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++)
                    t.SetPixel(x, h - 1 - y, pixels[y * w + x]);
            t.Apply();
            return t;
        }

        // ------------------------------------------------------------------
        // Примитивы (рисуют только в Repaint)
        // ------------------------------------------------------------------

        /// <summary>Картинка, растянутая на прямоугольник (через GUI.matrix — DrawTexture вырезан).</summary>
        public static void Tex(Rect r, Texture tex, Color tint)
        {
            if (_evt != EventType.Repaint || tex == null) return;
            if (r.width <= 0f || r.height <= 0f || tint.a <= 0f) return;
            float tw = tex.width, th = tex.height;
            if (tw <= 0f || th <= 0f) return;

            var m = GUI.matrix;
            GUI.matrix = m * Matrix4x4.TRS(new Vector3(r.x, r.y, 0f), Quaternion.identity,
                new Vector3(r.width / tw, r.height / th, 1f));
            var old = GUI.color;
            GUI.color = old * tint;
            _img.image = tex;
            GUI.Label(new Rect(0f, 0f, tw, th), _img, _imgStyle);
            GUI.color = old;
            GUI.matrix = m;
        }

        /// <summary>Залитый прямоугольник. Внутри скролла обрезается по видимой области.</summary>
        public static void Fill(Rect r, Color c)
        {
            if (_evt != EventType.Repaint) return;
            if (_clipOn)
            {
                float x0 = Mx.Max(r.xMin, _clip.xMin), y0 = Mx.Max(r.yMin, _clip.yMin);
                float x1 = Mx.Min(r.xMax, _clip.xMax), y1 = Mx.Min(r.yMax, _clip.yMax);
                if (x1 <= x0 || y1 <= y0) return;
                r = new Rect(x0, y0, x1 - x0, y1 - y0);
            }
            Tex(r, Texture2D.whiteTexture, c);
        }

        /// <summary>Прямоугольник со скруглёнными углами.</summary>
        public static void RoundRect(Rect r, float radius, Color c)
        {
            if (_evt != EventType.Repaint || Culled(r)) return;
            float rad = Mx.Min(radius, Mx.Min(r.width, r.height) * 0.5f);
            if (rad < 0.75f) { Fill(r, c); return; }
            bool clip = _clipOn; _clipOn = false;
            Fill(new Rect(r.x + rad, r.y, r.width - 2f * rad, r.height), c);
            Fill(new Rect(r.x, r.y + rad, rad, r.height - 2f * rad), c);
            Fill(new Rect(r.xMax - rad, r.y + rad, rad, r.height - 2f * rad), c);
            Tex(new Rect(r.x, r.y, rad, rad), _cTL, c);
            Tex(new Rect(r.xMax - rad, r.y, rad, rad), _cTR, c);
            Tex(new Rect(r.x, r.yMax - rad, rad, rad), _cBL, c);
            Tex(new Rect(r.xMax - rad, r.yMax - rad, rad, rad), _cBR, c);
            _clipOn = clip;
        }

        /// <summary>Карточка с рамкой: заливка fill и обводка border толщиной t.</summary>
        public static void Card(Rect r, Color fill, Color border, float radius = -1f, float t = 1.5f)
        {
            if (radius < 0f) radius = T.Radius;
            RoundRect(r, radius, border);
            RoundRect(Inset(r, t), Mx.Max(0f, radius - t), fill);
        }

        /// <summary>Мягкая тень под прямоугольником.</summary>
        public static void Shadow(Rect r, float radius = -1f, float size = 8f)
        {
            if (radius < 0f) radius = T.Radius;
            for (int i = 3; i >= 1; i--)
            {
                float g = size * i / 3f;
                RoundRect(new Rect(r.x - g * 0.5f, r.y - g * 0.2f + size * 0.35f, r.width + g, r.height + g),
                    radius + g * 0.5f, Alpha(T.Shadow, 0.45f));
            }
        }

        /// <summary>Рамка из 4 линий (без скругления).</summary>
        public static void Outline(Rect r, float t, Color c)
        {
            Fill(new Rect(r.x, r.y, r.width, t), c);
            Fill(new Rect(r.x, r.yMax - t, r.width, t), c);
            Fill(new Rect(r.x, r.y + t, t, r.height - 2f * t), c);
            Fill(new Rect(r.xMax - t, r.y + t, t, r.height - 2f * t), c);
        }

        /// <summary>Вертикальный градиент сверху вниз.</summary>
        public static void Gradient(Rect r, Color top, Color bottom)
        {
            if (_evt != EventType.Repaint || Culled(r)) return;
            Fill(r, bottom);
            Tex(r, _fade, top);
        }

        public static void Circle(Vector2 center, float radius, Color c)
        {
            Tex(new Rect(center.x - radius, center.y - radius, radius * 2f, radius * 2f), _circle, c);
        }

        public static void Ring(Vector2 center, float radius, Color c)
        {
            Tex(new Rect(center.x - radius, center.y - radius, radius * 2f, radius * 2f), _ring, c);
        }

        /// <summary>Линия под любым углом.</summary>
        public static void Line(Vector2 a, Vector2 b, float width, Color c)
        {
            if (_evt != EventType.Repaint) return;
            Vector2 d = b - a;
            float len = Mx.Sqrt(d.x * d.x + d.y * d.y);
            if (len < 0.01f) return;
            float ang = Mx.Atan2(d.y, d.x);
            var q = new Quaternion(0f, 0f, Mx.Sin(ang * 0.5f), Mx.Cos(ang * 0.5f));
            var m = GUI.matrix;
            GUI.matrix = m * Matrix4x4.TRS(new Vector3(a.x, a.y, 0f), q, Vector3.one);
            Tex(new Rect(0f, -width * 0.5f, len, width), Texture2D.whiteTexture, c);
            GUI.matrix = m;
        }

        /// <summary>Тонкий разделитель по центру прямоугольника.</summary>
        public static void Separator(Rect r)
        {
            Fill(new Rect(r.x, r.y + r.height * 0.5f - 0.5f, r.width, 1f), Alpha(T.Border, 0.8f));
        }

        /// <summary>Картинка. keepAspect — вписать с сохранением пропорций.</summary>
        public static void Image(Rect r, Texture tex, bool keepAspect = true, Color? tint = null)
        {
            if (tex == null || _evt != EventType.Repaint || Culled(r)) return;
            if (keepAspect)
            {
                float k = Mx.Min(r.width / tex.width, r.height / tex.height);
                float w = tex.width * k, h = tex.height * k;
                r = new Rect(r.x + (r.width - w) * 0.5f, r.y + (r.height - h) * 0.5f, w, h);
            }
            Tex(r, tex, tint ?? Color.white);
        }

        /// <summary>
        /// Спрайт игры. Работает только для спрайтов на отдельной текстуре:
        /// у спрайтов из атласа вырезать кусок без DrawTextureWithTexCoords нельзя.
        /// Возвращает false, если спрайт атласный.
        /// </summary>
        public static bool Image(Rect r, Sprite sprite, bool keepAspect = true)
        {
            if (sprite == null) return false;
            var tex = sprite.texture;
            if (tex == null) return false;
            var sr = sprite.rect;
            if (Mx.Abs(sr.width - tex.width) > 1f || Mx.Abs(sr.height - tex.height) > 1f) return false;
            Image(r, tex, keepAspect);
            return true;
        }

        // ------------------------------------------------------------------
        // Текст
        // ------------------------------------------------------------------
        private static GUIStyle _label;
        private static bool _rich, _measureOk = true;
        private static float _baseFont = 14f, _padT, _padL, _padH;
        private static int _textFrame = -1;

        private static void InitText()
        {
            if (_textFrame == Time.frameCount && _label != null) return;
            _textFrame = Time.frameCount;
            try
            {
                _label = GUI.skin.label;
                try { _rich = _label.richText; } catch { _rich = false; }
                try
                {
                    float lh = _label.lineHeight;
                    if (lh > 2f) _baseFont = lh / 1.17f;
                }
                catch { }
                try
                {
                    var p = _label.padding;
                    _padT = p.top; _padL = p.left; _padH = p.horizontal;
                }
                catch { }
            }
            catch { }
        }

        /// <summary>
        /// Текст. size — размер в виртуальных единицах (0 = T.FontSize).
        /// middle — по центру по вертикали (для одной строки).
        /// wrap — переносить по ширине (только Align.Left).
        /// </summary>
        public static void Text(Rect r, string s, float size = 0f, Color? color = null,
            Align align = Align.Left, bool middle = true, bool wrap = false)
        {
            if (_evt != EventType.Repaint || string.IsNullOrEmpty(s) || _label == null) return;
            if (Culled(r)) return;
            if (size <= 0f) size = T.FontSize;
            Color c = color ?? T.Text;

            float px = size * Scale;
            string txt;
            float k, lineH;
            Rect area;
            if (_rich)
            {
                // Чёткий текст: рисуем в пикселях с <size=N>.
                int ip = Mx.Max(1, (int)(px + 0.5f));
                txt = "<size=" + ip + ">" + s + "</size>";
                k = 1f;
                GUI.matrix = Matrix4x4.identity;
                area = new Rect(r.x * Scale, r.y * Scale, r.width * Scale, r.height * Scale);
                lineH = ip * 1.17f;
            }
            else
            {
                // richText выключен в скине — масштабируем шрифт матрицей.
                k = px / _baseFont;
                txt = s;
                GUI.matrix = Matrix4x4.TRS(new Vector3(r.x * Scale, r.y * Scale, 0f), Quaternion.identity,
                    new Vector3(k, k, 1f));
                area = new Rect(0f, 0f, r.width * Scale / k, r.height * Scale / k);
                lineH = _baseFont * 1.17f;
            }

            float y = area.y - _padT + (middle ? (area.height - lineH) * 0.5f : 0f);
            Rect lr;
            if (align == Align.Left)
            {
                float w = wrap ? area.width + _padH : 100000f;
                lr = new Rect(area.x - _padL, y, w, Mx.Max(area.height, lineH) + lineH);
            }
            else
            {
                float tw = MeasureRaw(txt, s, _rich ? px : _baseFont);
                float x = align == Align.Center ? area.x + (area.width - tw) * 0.5f : area.xMax - tw;
                lr = new Rect(x - _padL, y, tw + lineH * 2f, lineH * 2f);
            }

            var old = GUI.contentColor;
            GUI.contentColor = c;
            GUI.Label(lr, txt);
            GUI.contentColor = old;
            GUI.matrix = _base;
        }

        /// <summary>Ширина текста в виртуальных единицах.</summary>
        public static float Measure(string s, float size = 0f)
        {
            if (string.IsNullOrEmpty(s)) return 0f;
            if (size <= 0f) size = T.FontSize;
            float px = size * Scale;
            if (_rich)
            {
                int ip = Mx.Max(1, (int)(px + 0.5f));
                return MeasureRaw("<size=" + ip + ">" + s + "</size>", s, px) / Scale;
            }
            return MeasureRaw(s, s, _baseFont) * (px / _baseFont) / Scale;
        }

        private static float MeasureRaw(string txt, string plain, float fontPx)
        {
            if (_measureOk && _label != null)
            {
                try
                {
                    var v = _label.GetPreferredSize(txt, new Rect(0f, 0f, 100000f, 10000f));
                    if (v.x > 0f) return v.x - _padH;
                }
                catch (Exception e)
                {
                    _measureOk = false;
                    Log.LogWarning("[RedUI] GetPreferredSize недоступен, ширина текста оценивается: " + e.Message);
                }
            }
            return plain.Length * fontPx * 0.52f;
        }

        public static void Title(Rect r, string s, Align align = Align.Left)
        {
            Text(r, s, T.TitleFont, T.Text, align);
        }

        public static void Hint(Rect r, string s, Align align = Align.Left, bool wrap = true)
        {
            Text(r, s, T.SmallFont, T.TextDim, align, !wrap, wrap);
        }

        /// <summary>Строка «ключ ..... значение».</summary>
        public static void KeyValue(Rect r, string key, string value, Color? valueColor = null)
        {
            Text(r, key, 0f, T.TextDim, Align.Left);
            Text(r, value, 0f, valueColor ?? T.Text, Align.Right);
        }

        /// <summary>Овальная плашка с текстом. Возвращает ширину.</summary>
        public static float Badge(Vector2 pos, string text, Color bg, Color? fg = null, float size = 0f)
        {
            if (size <= 0f) size = T.SmallFont;
            float h = size * 1.6f;
            float w = Measure(text, size) + h * 0.9f;
            var r = new Rect(pos.x, pos.y, w, h);
            RoundRect(r, h * 0.5f, bg);
            Text(r, text, size, fg ?? Color.white, Align.Center);
            return w;
        }

        /// <summary>Использовать шрифт игры (берётся из любого UI.Text сцены).</summary>
        public static bool UseGameFont()
        {
            try
            {
                var t = UnityEngine.Object.FindFirstObjectByType<UnityEngine.UI.Text>();
                if (t == null || t.font == null) return false;
                GUI.skin.font = t.font;
                _textFrame = -1;
                InitText();
                Log.LogInfo("[RedUI] шрифт игры: " + t.font.name);
                return true;
            }
            catch (Exception e)
            {
                Log.LogWarning("[RedUI] UseGameFont: " + e.Message);
                return false;
            }
        }

        // ------------------------------------------------------------------
        // Геометрия
        // ------------------------------------------------------------------
        public static Rect Inset(Rect r, float d) { return new Rect(r.x + d, r.y + d, r.width - 2f * d, r.height - 2f * d); }
        public static Rect Inset(Rect r, float dx, float dy) { return new Rect(r.x + dx, r.y + dy, r.width - 2f * dx, r.height - 2f * dy); }

        /// <summary>Прямоугольник, привязанный к краю экрана. ax/ay: 0 — лево/верх, 0.5 — центр, 1 — право/низ.</summary>
        public static Rect Anchor(float ax, float ay, float w, float h, float offX = 0f, float offY = 0f)
        {
            return new Rect((W - w) * ax + offX, (H - h) * ay + offY, w, h);
        }

        private static bool Culled(Rect r)
        {
            if (!_clipOn) return false;
            return r.yMin < _clip.yMin - 0.5f || r.yMax > _clip.yMax + 0.5f
                || r.xMax < _clip.xMin || r.xMin > _clip.xMax;
        }

        // ------------------------------------------------------------------
        // Виджеты
        // ------------------------------------------------------------------

        /// <summary>Кнопка. Возвращает true в момент нажатия.</summary>
        public static bool Button(Rect r, string text, ButtonKind kind = ButtonKind.Secondary, bool enabled = true)
        {
            int id = NextId();
            if (Culled(r)) return false;
            var h = Interact(id, r, enabled);
            if (_evt == EventType.Repaint)
            {
                float p = Anim(id, h.Held ? 1f : 0f, 30f);
                var rr = Inset(r, p * 1.5f);
                Color bg = KindColor(kind);
                Color fg = KindText(kind);
                if (kind == ButtonKind.Ghost) bg = Alpha(T.Accent, 0.12f * p);
                else bg = Shade(bg, -0.18f * p);
                if (!enabled) { bg = Alpha(bg, 0.45f); fg = Alpha(fg, 0.5f); }

                RoundRect(rr, T.Radius, bg);
                if (kind != ButtonKind.Ghost)
                    RoundRect(new Rect(rr.x + 1f, rr.y + 1f, rr.width - 2f, rr.height * 0.45f), T.Radius - 1f,
                        Alpha(Color.white, 0.06f * (1f - p)));
                Text(rr, text, 0f, fg, Align.Center);
            }
            return h.Clicked;
        }

        /// <summary>Кнопка с картинкой и необязательной подписью справа от неё.</summary>
        public static bool IconButton(Rect r, Texture icon, string text = null, ButtonKind kind = ButtonKind.Secondary, bool enabled = true)
        {
            int id = NextId();
            if (Culled(r)) return false;
            var h = Interact(id, r, enabled);
            if (_evt == EventType.Repaint)
            {
                float p = Anim(id, h.Held ? 1f : 0f, 30f);
                var rr = Inset(r, p * 1.5f);
                Color bg = kind == ButtonKind.Ghost ? Alpha(T.Accent, 0.12f * p) : Shade(KindColor(kind), -0.18f * p);
                if (!enabled) bg = Alpha(bg, 0.45f);
                RoundRect(rr, T.Radius, bg);
                float isz = rr.height * 0.62f;
                if (string.IsNullOrEmpty(text))
                {
                    Image(new Rect(rr.center.x - isz * 0.5f, rr.center.y - isz * 0.5f, isz, isz), icon);
                }
                else
                {
                    float pad = (rr.height - isz) * 0.5f;
                    Image(new Rect(rr.x + pad, rr.y + pad, isz, isz), icon);
                    Text(new Rect(rr.x + pad * 2f + isz, rr.y, rr.width - pad * 3f - isz, rr.height), text, 0f, KindText(kind));
                }
            }
            return h.Clicked;
        }

        /// <summary>Переключатель (свитч). Нажатие по всей строке.</summary>
        public static bool Switch(Rect r, string label, bool value, bool enabled = true)
        {
            int id = NextId();
            if (Culled(r)) return value;
            var h = Interact(id, r, enabled);
            if (h.Clicked) value = !value;
            if (_evt == EventType.Repaint)
            {
                float t = Anim(id, value ? 1f : 0f, 16f);
                float sh = Mx.Min(r.height * 0.7f, 30f), sw = sh * 1.8f;
                var track = new Rect(r.xMax - sw, r.y + (r.height - sh) * 0.5f, sw, sh);
                RoundRect(track, sh * 0.5f, Mx.Lerp(T.Track, T.Accent, t));
                float kr = sh * 0.5f - 3f;
                var kc = new Vector2(track.x + sh * 0.5f + (sw - sh) * t, track.center.y);
                Circle(kc + new Vector2(0f, 1f), kr + 1f, Alpha(Color.black, 0.25f));
                Circle(kc, kr, Color.white);
                if (!string.IsNullOrEmpty(label))
                    Text(new Rect(r.x, r.y, r.width - sw - 10f, r.height), label, 0f, enabled ? T.Text : T.TextDim);
            }
            return value;
        }

        /// <summary>Чекбокс с подписью.</summary>
        public static bool Checkbox(Rect r, string label, bool value, bool enabled = true)
        {
            int id = NextId();
            if (Culled(r)) return value;
            var h = Interact(id, r, enabled);
            if (h.Clicked) value = !value;
            if (_evt == EventType.Repaint)
            {
                float t = Anim(id, value ? 1f : 0f, 20f);
                float b = Mx.Min(r.height * 0.75f, 28f);
                var box = new Rect(r.x, r.y + (r.height - b) * 0.5f, b, b);
                Card(box, Mx.Lerp(T.Track, T.Accent, t), Mx.Lerp(T.Border, T.Accent, t), T.Radius * 0.6f);
                if (t > 0.01f)
                {
                    var c = Alpha(T.AccentText, t);
                    Line(new Vector2(box.x + b * 0.24f, box.y + b * 0.52f), new Vector2(box.x + b * 0.43f, box.y + b * 0.72f), b * 0.12f, c);
                    Line(new Vector2(box.x + b * 0.41f, box.y + b * 0.72f), new Vector2(box.x + b * 0.78f, box.y + b * 0.3f), b * 0.12f, c);
                }
                Text(new Rect(r.x + b + 10f, r.y, r.width - b - 10f, r.height), label, 0f, enabled ? T.Text : T.TextDim);
            }
            return value;
        }

        /// <summary>Сегменты (радио-группа в одну строку). Возвращает выбранный индекс.</summary>
        public static int Segmented(Rect r, int selected, string[] options)
        {
            int n = options.Length;
            int baseId = NextId();
            for (int i = 0; i < n; i++) NextId();
            if (n == 0 || Culled(r)) return selected;

            float cw = r.width / n;
            for (int i = 0; i < n; i++)
            {
                var cr = new Rect(r.x + cw * i, r.y, cw, r.height);
                if (Interact(baseId + 1 + i, cr).Clicked) selected = i;
            }
            if (_evt == EventType.Repaint)
            {
                RoundRect(r, T.Radius, T.Track);
                float pos = Anim(baseId, selected, 18f);
                RoundRect(new Rect(r.x + cw * pos + 3f, r.y + 3f, cw - 6f, r.height - 6f), T.Radius - 2f, T.Accent);
                for (int i = 0; i < n; i++)
                {
                    float near = Mx.Clamp01(1f - Mx.Abs(pos - i));
                    Text(new Rect(r.x + cw * i, r.y, cw, r.height), options[i], 0f,
                        Mx.Lerp(T.TextDim, T.AccentText, near), Align.Center);
                }
            }
            return selected;
        }

        /// <summary>Вкладки с подчёркиванием.</summary>
        public static int Tabs(Rect r, int selected, string[] tabs)
        {
            int n = tabs.Length;
            int baseId = NextId();
            for (int i = 0; i < n; i++) NextId();
            if (n == 0) return selected;

            float cw = r.width / n;
            for (int i = 0; i < n; i++)
                if (Interact(baseId + 1 + i, new Rect(r.x + cw * i, r.y, cw, r.height)).Clicked) selected = i;

            if (_evt == EventType.Repaint)
            {
                Fill(new Rect(r.x, r.yMax - 1f, r.width, 1f), T.Border);
                float pos = Anim(baseId, selected, 18f);
                Fill(new Rect(r.x + cw * pos + cw * 0.15f, r.yMax - 3f, cw * 0.7f, 3f), T.Accent);
                for (int i = 0; i < n; i++)
                {
                    float near = Mx.Clamp01(1f - Mx.Abs(pos - i));
                    Text(new Rect(r.x + cw * i, r.y, cw, r.height - 3f), tabs[i], 0f,
                        Mx.Lerp(T.TextDim, T.Text, near), Align.Center);
                }
            }
            return selected;
        }

        /// <summary>Слайдер с перетаскиванием. format — формат числа ("0", "0.0", "P0").</summary>
        public static float Slider(Rect r, float value, float min, float max, string label = null, string format = "0.##")
        {
            int id = NextId();
            if (Culled(r)) return value;
            float labelH = string.IsNullOrEmpty(label) ? 0f : r.height * 0.45f;
            var bar = new Rect(r.x, r.y + labelH, r.width, r.height - labelH);
            var h = Interact(id, bar);
            if (h.Active && _down && max > min)
            {
                float k = Mx.Clamp01((_ptr.x - bar.x - 10f) / Mx.Max(1f, bar.width - 20f));
                value = min + k * (max - min);
            }
            value = Mx.Clamp(value, Mx.Min(min, max), Mx.Max(min, max));

            if (_evt == EventType.Repaint)
            {
                if (labelH > 0f)
                {
                    var lr = new Rect(r.x, r.y, r.width, labelH);
                    Text(lr, label, T.SmallFont, T.TextDim);
                    Text(lr, value.ToString(format), T.SmallFont, T.Text, Align.Right);
                }
                float t = max > min ? (value - min) / (max - min) : 0f;
                float th = 6f;
                var track = new Rect(bar.x + 10f, bar.center.y - th * 0.5f, bar.width - 20f, th);
                RoundRect(track, th * 0.5f, T.Track);
                RoundRect(new Rect(track.x, track.y, track.width * t, th), th * 0.5f, T.Accent);
                float grow = Anim(id, h.Active ? 1f : 0f, 20f);
                var kc = new Vector2(track.x + track.width * t, track.center.y);
                if (grow > 0.01f) Circle(kc, 14f + 6f * grow, Alpha(T.Accent, 0.25f * grow));
                Circle(kc + new Vector2(0f, 1f), 11f, Alpha(Color.black, 0.3f));
                Circle(kc, 10f, Color.white);
            }
            return value;
        }

        public static int SliderInt(Rect r, int value, int min, int max, string label = null)
        {
            return Mx.RoundToInt(Slider(r, value, min, max, label, "0"));
        }

        /// <summary>[-] значение [+]. Удержание кнопки повторяет шаг.</summary>
        public static int Stepper(Rect r, int value, int step = 1, int min = int.MinValue, int max = int.MaxValue, string format = null)
        {
            int idM = NextId(), idP = NextId();
            if (Culled(r)) return value;
            float b = r.height;
            var rm = new Rect(r.x, r.y, b, b);
            var rp = new Rect(r.xMax - b, r.y, b, b);
            var hm = Interact(idM, rm);
            var hp = Interact(idP, rp);
            if ((hm.Clicked && HeldFor(idM) < 0.45f) || Repeat(idM, hm)) value = SafeAdd(value, -step);
            if ((hp.Clicked && HeldFor(idP) < 0.45f) || Repeat(idP, hp)) value = SafeAdd(value, step);
            value = Mx.Clamp(value, min, max);

            if (_evt == EventType.Repaint)
            {
                RoundRect(r, T.Radius, T.Track);
                RoundRect(Inset(rm, hm.Held ? 4f : 3f), T.Radius - 2f, Shade(T.Button, hm.Held ? -0.2f : 0f));
                RoundRect(Inset(rp, hp.Held ? 4f : 3f), T.Radius - 2f, Shade(T.Button, hp.Held ? -0.2f : 0f));
                Text(rm, "−", T.TitleFont, T.ButtonText, Align.Center);
                Text(rp, "+", T.TitleFont, T.ButtonText, Align.Center);
                Text(new Rect(r.x + b, r.y, r.width - 2f * b, r.height),
                    format == null ? value.ToString() : value.ToString(format), 0f, T.Text, Align.Center);
            }
            return value;
        }

        private static int SafeAdd(int v, int d)
        {
            long x = (long)v + d;
            if (x > int.MaxValue) return int.MaxValue;
            if (x < int.MinValue) return int.MinValue;
            return (int)x;
        }

        private static float HeldFor(int id)
        {
            float start;
            return _holdStart.TryGetValue(id, out start) ? _now - start : 0f;
        }

        // Автоповтор при удержании: через 0.45 с, затем каждые 0.07 с (по Repaint).
        private static bool Repeat(int id, Hit h)
        {
            if (!h.Held || _evt != EventType.Repaint) return false;
            float start;
            if (!_holdStart.TryGetValue(id, out start)) return false;
            float held = _now - start;
            if (held < 0.45f) return false;
            float prev = held - _dt;
            return Mx.Floor((held - 0.45f) / 0.07f) != Mx.Floor((prev - 0.45f) / 0.07f) || prev < 0.45f;
        }

        /// <summary>Полоса прогресса t ∈ [0..1] с плавной анимацией.</summary>
        public static void Progress(Rect r, float t, string text = null, Color? color = null)
        {
            int id = NextId();
            if (_evt != EventType.Repaint || Culled(r)) return;
            float v = Anim(id, Mx.Clamp01(t), 10f);
            float rad = Mx.Min(T.Radius, r.height * 0.5f);
            RoundRect(r, rad, T.Track);
            if (v > 0.001f)
                RoundRect(new Rect(r.x, r.y, Mx.Max(rad * 2f, r.width * v), r.height), rad, color ?? T.Accent);
            if (!string.IsNullOrEmpty(text))
                Text(r, text, Mx.Min(T.FontSize, r.height * 0.7f), T.Text, Align.Center);
        }

        /// <summary>Панель без заголовка окна. Возвращает область для содержимого.</summary>
        public static Rect Panel(Rect r, string title = null)
        {
            BlockArea(r);
            Shadow(r);
            Card(r, T.Panel, T.Border);
            if (string.IsNullOrEmpty(title)) return Inset(r, T.Padding);
            var hr = new Rect(r.x + T.Padding, r.y + 6f, r.width - 2f * T.Padding, T.HeaderHeight - 6f);
            Text(hr, title, T.TitleFont, T.Text);
            return new Rect(r.x + T.Padding, r.y + T.HeaderHeight, r.width - 2f * T.Padding, r.height - T.HeaderHeight - T.Padding);
        }

        /// <summary>
        /// Окно с заголовком. Возвращает true, если содержимое надо рисовать
        /// (открыто и не свёрнуто); область — w.Content.
        /// </summary>
        public static bool Window(WindowState w)
        {
            int idDrag = NextId(), idClose = NextId(), idFold = NextId();
            if (!w.Open) return false;

            float hh = T.HeaderHeight;
            float fullH = w.Collapsed ? hh : w.Rect.height;
            // Не даём утащить окно за экран.
            w.Rect.x = Mx.Clamp(w.Rect.x, -w.Rect.width + 80f, W - 80f);
            w.Rect.y = Mx.Clamp(w.Rect.y, 0f, H - hh);
            var r = new Rect(w.Rect.x, w.Rect.y, w.Rect.width, fullH);
            var header = new Rect(r.x, r.y, r.width, hh);

            float bs = hh - 14f;
            var rClose = new Rect(header.xMax - bs - 8f, header.y + 7f, bs, bs);
            var rFold = new Rect(rClose.x - (w.Closable ? bs + 6f : 0f), header.y + 7f, bs, bs);
            if (!w.Closable) rFold = rClose;

            bool closeClicked = w.Closable && Interact(idClose, rClose).Clicked;
            bool foldClicked = w.Collapsible && Interact(idFold, rFold).Clicked;

            var dh = Interact(idDrag, header, w.Draggable);
            if (dh.Pressed) w.DragOffset = _ptr - new Vector2(w.Rect.x, w.Rect.y);
            if (dh.Active && _down && w.Draggable)
            {
                w.Rect.x = _ptr.x - w.DragOffset.x;
                w.Rect.y = _ptr.y - w.DragOffset.y;
            }
            if (closeClicked) w.Open = false;
            if (foldClicked) w.Collapsed = !w.Collapsed;

            BlockArea(r);
            if (_evt == EventType.Repaint)
            {
                Shadow(r, T.Radius, dh.Active ? 14f : 8f);
                Card(r, T.Panel, T.Border);
                var hdr = Inset(header, 1.5f);
                RoundRect(hdr, T.Radius - 1.5f, T.Header);
                if (!w.Collapsed) Fill(new Rect(hdr.x, hdr.yMax - T.Radius, hdr.width, T.Radius), T.Header);
                Text(new Rect(header.x + T.Padding, header.y, rFold.x - header.x - T.Padding - 4f, hh),
                    w.Title, T.FontSize + 1f, T.Text);

                if (w.Closable) DrawCross(rClose, Shade(T.TextDim, 0.2f));
                if (w.Collapsible) DrawChevron(rFold, !w.Collapsed, T.TextDim);
            }

            w.Content = new Rect(r.x + T.Padding, r.y + hh + T.Padding * 0.7f,
                r.width - 2f * T.Padding, w.Rect.height - hh - T.Padding * 1.7f);
            return !w.Collapsed;
        }

        private static void DrawCross(Rect r, Color c)
        {
            float k = r.width * 0.28f;
            var a = r.center;
            Line(a + new Vector2(-k, -k), a + new Vector2(k, k), 2.5f, c);
            Line(a + new Vector2(-k, k), a + new Vector2(k, -k), 2.5f, c);
        }

        private static void DrawChevron(Rect r, bool down, Color c)
        {
            float k = r.width * 0.25f;
            var a = r.center;
            float dy = down ? k * 0.5f : -k * 0.5f;
            Line(a + new Vector2(-k, -dy), a + new Vector2(0f, dy), 2.5f, c);
            Line(a + new Vector2(0f, dy), a + new Vector2(k, -dy), 2.5f, c);
        }

        /// <summary>
        /// Плавающая круглая кнопка, которую можно перетаскивать (лаунчер меню).
        /// Возвращает true при тапе (не при перетаскивании).
        /// </summary>
        public static bool FloatingButton(ref Vector2 pos, string text, float size = 64f, ButtonKind kind = ButtonKind.Primary)
        {
            int id = NextId();
            pos.x = Mx.Clamp(pos.x, size * 0.5f, W - size * 0.5f);
            pos.y = Mx.Clamp(pos.y, size * 0.5f, H - size * 0.5f);
            var r = new Rect(pos.x - size * 0.5f, pos.y - size * 0.5f, size, size);
            var h = Interact(id, r);
            bool clicked = false;
            if (h.Pressed) _fbMoved = false;
            if (h.Active && _down)
            {
                var d = _ptr - _pressPos;
                if (_fbMoved || d.sqrMagnitude > 100f)
                {
                    _fbMoved = true;
                    pos = _ptr;
                }
            }
            if (_releaseEvt && h.Active && !_fbMoved && r.Contains(_ptr)) clicked = true;

            if (_evt == EventType.Repaint)
            {
                float p = Anim(id, h.Held ? 1f : 0f, 25f);
                float rad = size * 0.5f * (1f - 0.06f * p);
                Circle(pos + new Vector2(0f, 3f), rad + 2f, Alpha(Color.black, 0.3f));
                Circle(pos, rad, Shade(KindColor(kind), -0.15f * p));
                Ring(pos, rad, Alpha(Color.white, 0.25f));
                Text(new Rect(pos.x - rad, pos.y - rad, rad * 2f, rad * 2f), text, size * 0.3f, KindText(kind), Align.Center);
            }
            return clicked;
        }
        private static bool _fbMoved;

        // ------------------------------------------------------------------
        // Прокрутка
        // ------------------------------------------------------------------

        /// <summary>
        /// Начать прокручиваемую область. Возвращает прямоугольник контента
        /// (сдвинутый на прокрутку): раскладывайте элементы внутри него.
        /// IMGUI-клиппинг вырезан, поэтому элементы, выходящие за край,
        /// не рисуются целиком (Fill обрезается точно).
        /// </summary>
        public static Rect BeginScroll(ScrollState s, Rect view, float contentHeight)
        {
            s.Id = NextId();
            s.View = view;
            s.ContentHeight = contentHeight;
            float maxY = Mx.Max(0f, contentHeight - view.height);

            var h = Interact(s.Id, view);
            if (h.Pressed) { s.PressY = s.Y; s.Velocity = 0f; }

            // Перехват: начали жать на кнопку в списке, но повели палец — это скролл.
            if (_down && _active != s.Id && _active > 0 && view.Contains(_pressPos)
                && Mx.Abs(_ptr.y - _pressPos.y) > 12f && _layer >= _capture)
            {
                _active = s.Id;
                s.PressY = s.Y + (_ptr.y - _pressPos.y);
            }

            if (_active == s.Id && _down)
            {
                float target = s.PressY - (_ptr.y - _pressPos.y);
                if (_evt == EventType.Repaint && _dt > 0f) s.Velocity = (target - s.Y) / _dt;
                s.Y = target;
            }
            else if (_evt == EventType.Repaint)
            {
                s.Y += s.Velocity * _dt;
                s.Velocity *= Mx.Exp(-5f * _dt);
                if (Mx.Abs(s.Velocity) < 5f) s.Velocity = 0f;
            }

            // Резинка на краях.
            if (_evt == EventType.Repaint && !(_active == s.Id && _down))
            {
                if (s.Y < 0f) { s.Y += (0f - s.Y) * (1f - Mx.Exp(-14f * _dt)); s.Velocity = 0f; }
                if (s.Y > maxY) { s.Y += (maxY - s.Y) * (1f - Mx.Exp(-14f * _dt)); s.Velocity = 0f; }
            }
            s.Y = Mx.Clamp(s.Y, -view.height * 0.3f, maxY + view.height * 0.3f);

            if (_evt == EventType.Repaint) RoundRect(view, T.Radius, Alpha(T.Track, 0.5f));

            _clip = view;
            _clipOn = true;
            return new Rect(view.x, view.y - s.Y, view.width - 8f, contentHeight);
        }

        public static void EndScroll(ScrollState s)
        {
            _clipOn = false;
            if (_evt != EventType.Repaint) return;
            var v = s.View;
            if (s.ContentHeight > v.height)
            {
                float k = v.height / s.ContentHeight;
                float bh = Mx.Max(24f, v.height * k);
                float maxY = s.ContentHeight - v.height;
                float t = Mx.Clamp01(s.Y / maxY);
                var bar = new Rect(v.xMax - 6f, v.y + 4f + (v.height - 8f - bh) * t, 4f, bh - 0f);
                RoundRect(bar, 2f, Alpha(T.TextDim, _active == s.Id ? 0.8f : 0.4f));
            }
        }

        /// <summary>Элемент целиком в видимой области прокрутки (или скролла нет).</summary>
        public static bool Visible(Rect r) { return !Culled(r); }

        // ------------------------------------------------------------------
        // Выпадающий список
        // ------------------------------------------------------------------
        private static int _ddOpen, _ddResultFor, _ddResult = -1, _ddSel, _ddSeenFrame;
        private static Rect _ddAnchor;
        private static string[] _ddOptions;

        public static int Dropdown(Rect r, int selected, string[] options)
        {
            int id = NextId();
            if (_ddResultFor == id && _ddResult >= 0)
            {
                selected = _ddResult;
                _ddResult = -1;
                _ddResultFor = 0;
            }
            if (Culled(r)) return selected;

            var h = Interact(id, r);
            if (h.Clicked && _ddOpen == 0)
            {
                _ddOpen = id;
                _ddSel = selected;
                _ddSeenFrame = Time.frameCount;
            }
            if (_ddOpen == id)
            {
                _ddAnchor = r;
                _ddOptions = options;
                _ddSeenFrame = Time.frameCount;
            }

            if (_evt == EventType.Repaint)
            {
                bool open = _ddOpen == id;
                Card(r, T.Track, open ? T.Accent : T.Border);
                string cur = selected >= 0 && selected < options.Length ? options[selected] : "—";
                Text(new Rect(r.x + 12f, r.y, r.width - r.height - 12f, r.height), cur);
                DrawChevron(new Rect(r.xMax - r.height, r.y, r.height, r.height), !open, T.TextDim);
            }
            return selected;
        }

        private static void DrawDropdownPopup()
        {
            if (_ddOpen == 0) return;
            // Владелец списка не рисовался (окно закрыли) — закрываем.
            if (Time.frameCount - _ddSeenFrame > 1 || _ddOptions == null) { _ddOpen = 0; return; }

            float ih = Mx.Max(40f, _ddAnchor.height);
            int n = _ddOptions.Length;
            float hList = Mx.Min(n * ih, H * 0.6f);
            int shown = Mx.Max(1, (int)(hList / ih));
            hList = shown * ih;
            float y = _ddAnchor.yMax + 4f;
            if (y + hList > H - 8f) y = _ddAnchor.y - hList - 4f;
            var list = new Rect(_ddAnchor.x, y, _ddAnchor.width, hList);

            int first = Mx.Clamp(_ddSel - shown / 2, 0, Mx.Max(0, n - shown));
            int baseId = NextId();
            for (int i = 0; i < shown; i++) NextId();

            BlockArea(new Rect(0f, 0f, W, H));
            if (_evt == EventType.Repaint)
            {
                Shadow(list);
                Card(list, T.PanelAlt, T.Border);
            }
            for (int i = 0; i < shown && first + i < n; i++)
            {
                int idx = first + i;
                var ir = new Rect(list.x + 4f, list.y + i * ih + 2f, list.width - 8f, ih - 4f);
                var h = Interact(baseId + 1 + i, ir);
                if (_evt == EventType.Repaint)
                {
                    if (idx == _ddSel) RoundRect(ir, T.Radius - 2f, Alpha(T.Accent, 0.25f));
                    else if (h.Held) RoundRect(ir, T.Radius - 2f, Alpha(T.Text, 0.08f));
                    Text(Inset(ir, 10f, 0f), _ddOptions[idx], 0f, idx == _ddSel ? T.Accent : T.Text);
                }
                if (h.Clicked)
                {
                    _ddResult = idx;
                    _ddResultFor = _ddOpen;
                    _ddOpen = 0;
                    return;
                }
            }
            // Тап мимо списка — закрыть.
            if (_releaseEvt && !list.Contains(_ptr) && _active <= 0) { _ddOpen = 0; UseEvent(); }
        }

        // ------------------------------------------------------------------
        // Поле ввода (системная клавиатура Android / клавиатура ПК)
        // ------------------------------------------------------------------
        private static int _kbId;
        private static bool _kbHit;
        private static string _kbText = "";
        private static TouchScreenKeyboard _kb;

        public static string TextField(Rect r, string value, string placeholder = "", bool numeric = false)
        {
            int id = NextId();
            if (value == null) value = "";
            if (Culled(r)) return value;
            var h = Interact(id, r);
            if (h.Inside && _pressEvt) _kbHit = true;

            if (h.Clicked && _kbId != id)
            {
                Unfocus();
                _kbId = id;
                _kbText = value;
                try
                {
                    if (TouchScreenKeyboard.isSupported)
                        _kb = TouchScreenKeyboard.Open(value,
                            numeric ? TouchScreenKeyboardType.NumberPad : TouchScreenKeyboardType.Default,
                            false, false, false);
                }
                catch (Exception e) { _kb = null; Log.LogWarning("[RedUI] клавиатура: " + e.Message); }
            }

            bool focused = _kbId == id;
            if (focused)
            {
                if (_kb != null)
                {
                    try
                    {
                        string t = _kb.text;
                        if (t != null) _kbText = t;
                        var st = _kb.status;
                        if (st == TouchScreenKeyboard.Status.Canceled) { _kbText = value; Unfocus(); }
                        else if (st != TouchScreenKeyboard.Status.Visible) Unfocus();
                    }
                    catch { Unfocus(); }
                }
                else
                {
                    var e = Event.current;
                    if (_evt == EventType.KeyDown && e != null)
                    {
                        var kc = e.keyCode;
                        if (kc == KeyCode.Return || kc == KeyCode.KeypadEnter || kc == KeyCode.Escape) Unfocus();
                        else if (kc == KeyCode.Backspace)
                        {
                            if (_kbText.Length > 0) _kbText = _kbText.Substring(0, _kbText.Length - 1);
                        }
                        else
                        {
                            char ch = e.character;
                            if (ch != '\0' && !char.IsControl(ch) && (!numeric || char.IsDigit(ch) || ch == '-' || ch == '.' || ch == ','))
                                _kbText += ch;
                        }
                        e.Use();
                    }
                }
                value = _kbText;
            }

            if (_evt == EventType.Repaint)
            {
                Card(r, T.Track, focused ? T.Accent : T.Border);
                var tr = new Rect(r.x + 12f, r.y, r.width - 24f, r.height);
                if (value.Length == 0 && !focused) Text(tr, placeholder, 0f, Alpha(T.TextDim, 0.8f));
                else
                {
                    bool caret = focused && (_now % 1f) < 0.55f;
                    Text(tr, value + (caret ? "|" : ""), 0f, T.Text);
                }
            }
            return value;
        }

        public static int IntField(Rect r, int value, string placeholder = "")
        {
            string s = TextField(r, value.ToString(), placeholder, true);
            int v;
            return int.TryParse(s, out v) ? v : (s.Length == 0 || s == "-" ? 0 : value);
        }

        private static void Unfocus()
        {
            if (_kb != null)
            {
                try { _kb.active = false; } catch { }
                _kb = null;
            }
            _kbId = 0;
        }

        // ------------------------------------------------------------------
        // Диалоги
        // ------------------------------------------------------------------
        private class Dialog
        {
            public string Title, Message;
            public string[] Buttons;
            public Action<int> OnResult;
            public float Time0;
        }
        private static readonly List<Dialog> _dialogs = new List<Dialog>();

        /// <summary>Модальный диалог. onResult получает индекс кнопки (-1 — закрыли тапом мимо).</summary>
        public static void ShowDialog(string title, string message, string[] buttons, Action<int> onResult = null)
        {
            if (buttons == null || buttons.Length == 0) buttons = new[] { "OK" };
            _dialogs.Add(new Dialog { Title = title, Message = message, Buttons = buttons, OnResult = onResult, Time0 = Time.unscaledTime });
        }

        public static void Confirm(string title, string message, Action onYes, string yes = "Да", string no = "Отмена")
        {
            ShowDialog(title, message, new[] { no, yes }, i => { if (i == 1 && onYes != null) onYes(); });
        }

        private static void DrawDialog()
        {
            if (_dialogs.Count == 0) return;
            var d = _dialogs[0];
            float a = Mx.Clamp01((_now - d.Time0) / 0.15f);

            BlockArea(new Rect(0f, 0f, W, H));
            float dw = Mx.Min(560f, W - 40f);
            float msgH = d.Message == null ? 0f : Mx.Max(30f, (Measure(d.Message) / (dw - 2f * T.Padding) + 1f) * T.FontSize * 1.35f);
            float dh = T.HeaderHeight + msgH + 70f + T.Padding;
            var r = new Rect((W - dw) * 0.5f, (H - dh) * 0.5f + (1f - a) * 20f, dw, dh);

            int baseId = NextId();
            for (int i = 0; i < d.Buttons.Length; i++) NextId();

            if (_evt == EventType.Repaint)
            {
                Fill(new Rect(0f, 0f, W, H), Alpha(T.Overlay, a));
                var oldC = GUI.color;
                GUI.color = new Color(1f, 1f, 1f, a);
                Shadow(r, T.Radius, 16f);
                Card(r, T.Panel, T.Border);
                Text(new Rect(r.x + T.Padding, r.y + 4f, r.width - 2f * T.Padding, T.HeaderHeight), d.Title, T.TitleFont);
                if (d.Message != null)
                    Text(new Rect(r.x + T.Padding, r.y + T.HeaderHeight, r.width - 2f * T.Padding, msgH), d.Message, 0f, T.TextDim, Align.Left, false, true);
                GUI.color = oldC;
            }

            var L = new UILayout(new Rect(r.x + T.Padding, r.yMax - 56f - T.Padding * 0.5f, r.width - 2f * T.Padding, 50f), 10f);
            var cols = L.Row(50f, d.Buttons.Length);
            int result = -2;
            for (int i = 0; i < d.Buttons.Length; i++)
            {
                // Кнопки рисуем через общий Button, но со своими ID.
                int saved = _id; _id = baseId + i;
                if (Button(cols[i], d.Buttons[i], i == d.Buttons.Length - 1 ? ButtonKind.Primary : ButtonKind.Secondary))
                    result = i;
                _id = saved;
            }
            if (result == -2 && _releaseEvt && !r.Contains(_ptr) && _active <= 0) result = -1;

            if (result != -2)
            {
                _dialogs.RemoveAt(0);
                UseEvent();
                try { if (d.OnResult != null) d.OnResult(result); }
                catch (Exception e) { Log.LogError("[RedUI] dialog callback: " + e); }
            }
        }

        // ------------------------------------------------------------------
        // Уведомления
        // ------------------------------------------------------------------
        private class ToastItem { public string Text; public Color Color; public float Until, Start; }
        private static readonly List<ToastItem> _toasts = new List<ToastItem>();

        /// <summary>Всплывающее уведомление сверху экрана.</summary>
        public static void Toast(string text, Color? color = null, float seconds = 2.5f)
        {
            float now = Time.unscaledTime;
            _toasts.Add(new ToastItem { Text = text, Color = color ?? T.Accent, Start = now, Until = now + seconds });
            if (_toasts.Count > 5) _toasts.RemoveAt(0);
        }

        private static void DrawToasts()
        {
            if (_evt != EventType.Repaint || _toasts.Count == 0) return;
            float now = _now;
            float y = 16f;
            for (int i = 0; i < _toasts.Count; i++)
            {
                var t = _toasts[i];
                if (now > t.Until) { _toasts.RemoveAt(i); i--; continue; }
                float a = Mx.Clamp01((now - t.Start) / 0.2f) * Mx.Clamp01((t.Until - now) / 0.4f);
                float w = Mx.Min(W - 40f, Measure(t.Text) + 60f);
                var r = new Rect((W - w) * 0.5f, y - (1f - a) * 12f, w, 46f);
                var old = GUI.color;
                GUI.color = new Color(1f, 1f, 1f, a);
                Shadow(r, 23f, 8f);
                RoundRect(r, 23f, T.PanelAlt);
                Circle(new Vector2(r.x + 22f, r.center.y), 6f, t.Color);
                Text(new Rect(r.x + 36f, r.y, r.width - 48f, r.height), t.Text, 0f, T.Text);
                GUI.color = old;
                y += 54f * a;
            }
        }

        // ------------------------------------------------------------------
        // Графики
        // ------------------------------------------------------------------

        /// <summary>Линейный график. min/max — NaN = автомасштаб.</summary>
        public static void LineChart(Rect r, IList<float> values, Color? color = null, float min = float.NaN, float max = float.NaN, bool fill = true)
        {
            if (_evt != EventType.Repaint || Culled(r)) return;
            RoundRect(r, T.Radius, Alpha(T.Track, 0.6f));
            if (values == null || values.Count < 2) return;
            float lo = min, hi = max;
            if (float.IsNaN(lo) || float.IsNaN(hi))
            {
                float a = float.MaxValue, b = float.MinValue;
                for (int i = 0; i < values.Count; i++) { a = Mx.Min(a, values[i]); b = Mx.Max(b, values[i]); }
                if (float.IsNaN(lo)) lo = a;
                if (float.IsNaN(hi)) hi = b;
            }
            if (hi - lo < 1e-6f) { hi += 1f; lo -= 1f; }
            var c = color ?? T.Accent;
            var inner = Inset(r, 10f);
            for (int g = 1; g < 4; g++)
                Fill(new Rect(inner.x, inner.y + inner.height * g / 4f, inner.width, 1f), Alpha(T.Border, 0.5f));

            int n = values.Count;
            float step = inner.width / (n - 1);
            Vector2 prev = Vector2.zero;
            for (int i = 0; i < n; i++)
            {
                float t = (values[i] - lo) / (hi - lo);
                var p = new Vector2(inner.x + step * i, inner.yMax - t * inner.height);
                if (fill && step >= 1f)
                    Fill(new Rect(p.x - step * 0.5f, p.y, step, inner.yMax - p.y), Alpha(c, 0.12f));
                if (i > 0) Line(prev, p, 2.5f, c);
                prev = p;
            }
            Circle(prev, 4.5f, c);
        }

        /// <summary>Столбчатая диаграмма с подписями (labels можно null).</summary>
        public static void BarChart(Rect r, IList<float> values, IList<string> labels = null, Color? color = null)
        {
            if (_evt != EventType.Repaint || Culled(r) || values == null || values.Count == 0) return;
            RoundRect(r, T.Radius, Alpha(T.Track, 0.6f));
            float hi = 0f;
            for (int i = 0; i < values.Count; i++) hi = Mx.Max(hi, values[i]);
            if (hi <= 0f) hi = 1f;
            var inner = Inset(r, 10f);
            float labelH = labels != null ? T.SmallFont * 1.4f : 0f;
            float bw = inner.width / values.Count;
            for (int i = 0; i < values.Count; i++)
            {
                float t = Mx.Clamp01(values[i] / hi);
                float bh = (inner.height - labelH) * t;
                var b = new Rect(inner.x + bw * i + bw * 0.15f, inner.yMax - labelH - bh, bw * 0.7f, bh);
                RoundRect(b, Mx.Min(4f, b.width * 0.5f), color ?? T.Accent);
                if (labels != null && i < labels.Count)
                    Text(new Rect(inner.x + bw * i, inner.yMax - labelH, bw, labelH), labels[i], T.SmallFont, T.TextDim, Align.Center);
            }
        }

        // ------------------------------------------------------------------
        // Числа
        // ------------------------------------------------------------------

        /// <summary>12 345 → "12.3K", 4 500 000 → "4.5M".</summary>
        public static string Num(double v)
        {
            double a = Math.Abs(v);
            if (a >= 1e9) return (v / 1e9).ToString("0.#") + "B";
            if (a >= 1e6) return (v / 1e6).ToString("0.#") + "M";
            if (a >= 1e4) return (v / 1e3).ToString("0.#") + "K";
            return ((long)v).ToString();
        }

        // ------------------------------------------------------------------
        // Блокировка ввода игры
        // ------------------------------------------------------------------
        private static bool _patched, _esCaptured, _esWasEnabled;
        private static EventSystem _es;
        private static int _gateFrame = -1;
        private static bool _gateCaptured, _gateBlocked;

        // Вариант без Harmony: выключаем EventSystem, пока палец на нашем UI.
        private static void UpdateGameInput()
        {
            if (_patched) return;
            bool block = BlockGameInput && (ModalOpen || (_down && _pressOnUI));
            try
            {
                if (block && !_esCaptured)
                {
                    _es = EventSystem.current;
                    if (_es != null)
                    {
                        _esWasEnabled = _es.enabled;
                        _es.enabled = false;
                        _esCaptured = true;
                    }
                }
                else if (!block && _esCaptured)
                {
                    if (_es != null) _es.enabled = _esWasEnabled;
                    _esCaptured = false;
                    _es = null;
                }
            }
            catch { _esCaptured = false; }
        }

        /// <summary>
        /// Ввод игры сейчас должен игнорироваться (палец начал нажатие на UI мода
        /// или открыт диалог). Можно звать из своих Harmony-префиксов.
        /// </summary>
        public static bool GameInputBlocked()
        {
            int f = Time.frameCount;
            if (f == _gateFrame) return _gateBlocked;
            _gateFrame = f;
            bool down = Input.touchCount > 0 || Input.GetMouseButton(0);
            bool began = Input.GetMouseButtonDown(0)
                || (Input.touchCount > 0 && Input.GetTouch(0).phase == TouchPhase.Began);
            if (began) _gateCaptured = IsPointerOverUI();
            _gateBlocked = BlockGameInput && (ModalOpen || _gateCaptured);
            if (!down && !began) _gateCaptured = false;
            return _gateBlocked;
        }

        private static bool GatePrefix() { return !GameInputBlocked(); }

        /// <summary>
        /// Точная блокировка: Harmony-префиксы на EventSystem.Update (кнопки игры),
        /// CameraScr.Update (перетаскивание карты) и ClickOnScr.Update (тап по карте).
        /// Вызывать один раз в Load() плагина. Без неё работает только выключение EventSystem.
        /// </summary>
        public static void InstallInputBlock(string harmonyId)
        {
            try
            {
                PrepareHarmonyCache();
                var h = new HarmonyLib.Harmony(harmonyId);
                var pre = new HarmonyLib.HarmonyMethod(typeof(RedUI).GetMethod("GatePrefix",
                    System.Reflection.BindingFlags.Static | System.Reflection.BindingFlags.NonPublic));
                int ok = 0;
                ok += TryPatch(h, typeof(EventSystem), "Update", pre);
                ok += TryPatch(h, typeof(CameraScr), "Update", pre);
                ok += TryPatch(h, typeof(ClickOnScr), "Update", pre);
                _patched = ok > 0;
                Log.LogInfo("[RedUI] блокировка ввода: патчей " + ok + "/3");
            }
            catch (Exception e) { Log.LogWarning("[RedUI] InstallInputBlock: " + e); }
        }

        private static int TryPatch(HarmonyLib.Harmony h, Type t, string method, HarmonyLib.HarmonyMethod pre)
        {
            try
            {
                var m = HarmonyLib.AccessTools.Method(t, method);
                if (m == null) { Log.LogWarning("[RedUI] нет метода " + t.Name + "." + method); return 0; }
                h.Patch(m, prefix: pre);
                return 1;
            }
            catch (Exception e)
            {
                Log.LogWarning("[RedUI] патч " + t.Name + "." + method + ": " + e.Message);
                return 0;
            }
        }

        // Под FusionCore HOME недоступен, а MonoMod пишет туда вспомогательный .so.
        private static void PrepareHarmonyCache()
        {
            try
            {
                string pkg = System.IO.File.ReadAllText("/proc/self/cmdline").Split('\0')[0].Split(':')[0].Trim();
                if (pkg.Length == 0) return;
                foreach (var dir in new[] { "/data/data/" + pkg + "/cache/redmod", "/data/user/0/" + pkg + "/cache/redmod" })
                {
                    try
                    {
                        System.IO.Directory.CreateDirectory(dir);
                        var probe = System.IO.Path.Combine(dir, ".probe");
                        System.IO.File.WriteAllText(probe, "ok");
                        System.IO.File.Delete(probe);
                        foreach (var v in new[] { "HOME", "XDG_CACHE_HOME", "TMPDIR", "TMP", "TEMP" })
                            Environment.SetEnvironmentVariable(v, dir);
                        return;
                    }
                    catch { }
                }
            }
            catch { }
        }
    }
}
