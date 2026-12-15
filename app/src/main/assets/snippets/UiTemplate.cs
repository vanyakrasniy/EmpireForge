// __ASM__ — мод с интерфейсом на RedUI (EmpireForge)
// Плавающая кнопка открывает окно с вкладками. Всё, что ниже ModPanel,
// — библиотека RedUI: её можно не трогать. Справка: docs/MODDING.md, раздел 11.
using System;
using System.Collections.Generic;
using BepInEx;
using BepInEx.Unity.IL2CPP;
using UnityEngine;
using RedModUI;

namespace __ASM__
{
    [BepInPlugin("com.redmod.__ASM__", "__ASM__", "1.0.0")]
    public class ModEntry : BasePlugin
    {
        public override void Load()
        {
            Log.LogInfo("[__ASM__] loaded");

            // Тапы по окну мода не нажимают кнопки игры и не двигают карту.
            RedUI.InstallInputBlock("com.redmod.__ASM__.input");

            try
            {
                Il2CppInterop.Runtime.Injection.ClassInjector.RegisterTypeInIl2Cpp<ModPanel>();
                AddComponent<ModPanel>();
            }
            catch (Exception e) { Log.LogError("[__ASM__] inject: " + e); }
        }
    }

    public class ModPanel : MonoBehaviour
    {
        // Обязателен для инжектированных типов.
        public ModPanel(IntPtr ptr) : base(ptr) { }

        private Vector2 _fab = new Vector2(60f, 600f);
        private readonly WindowState _win = new WindowState("__ASM__", 300f, 70f, 620f, 560f);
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

