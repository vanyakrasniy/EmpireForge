package com.redmod.loader.core

/**
 * Готовые куски C#-кода для редактора.
 *
 * Вставляются в позицию курсора, поэтому рассчитаны на вставку ВНУТРИ класса
 * (кроме шаблонов целого файла — они в [ModRepository]).
 *
 * В этой сборке Unity из IMGUI вырезаны GUI.Button/GUILayout, поэтому все
 * виджеты ниже построены на GUI.Box/GUI.Label + Event.current.
 */
data class Snippet(
    val title: String,
    val hint: String,
    val code: String,
    /** Нужна библиотека RedUI: при вставке она добавится в конец файла. */
    val needsRedUi: Boolean = false,
    /** Сниппет — сама библиотека RedUI (вставляется в конец файла, а не в курсор). */
    val isLibrary: Boolean = false
)

object Snippets {

    private val uiKit = Snippet(
        title = "Простой UI-кит (без RedUI)",
        hint = "Вставьте внутрь класса MonoBehaviour. Затем вызывайте UIBegin() в начале OnGUI.",
        code = """
// ===== UI kit (вставьте внутрь класса MonoBehaviour) =====
private const float BaseW = 1280f;
private const float BaseH = 620f;
private float _uiScale = 1f, _uiOffX, _uiOffY;

private void UIBegin()
{
    _uiScale = Mathf.Min(Screen.width / BaseW, Screen.height / BaseH);
    if (_uiScale <= 0.01f) _uiScale = 1f;
    _uiOffX = (Screen.width - BaseW * _uiScale) * 0.5f;
    _uiOffY = (Screen.height - BaseH * _uiScale) * 0.5f;
}

private float S(float v) { return v * _uiScale; }

private Rect R(float x, float y, float w, float h)
{
    return new Rect(_uiOffX + x * _uiScale, _uiOffY + y * _uiScale, w * _uiScale, h * _uiScale);
}

// GUI.Button в этой сборке Unity вырезан: рисуем Box и ловим тап.
private bool Button(Rect r, string text)
{
    GUI.Box(r, text);
    var e = Event.current;
    if (e == null || e.type != EventType.MouseUp) return false;
    if (!r.Contains(e.mousePosition)) return false;
    e.Use();
    return true;
}

// Возвращает новое значение переключателя.
private bool Toggle(Rect r, string text, bool value)
{
    if (Button(r, (value ? "[x] " : "[ ] ") + text)) return !value;
    return value;
}

// Тап слева — минус, справа — плюс.
private int Stepper(Rect r, string text, int value, int step, int min, int max)
{
    float hw = r.width * 0.5f;
    if (Button(new Rect(r.x, r.y, hw, r.height), "- " + text)) value -= step;
    if (Button(new Rect(r.x + hw, r.y, hw, r.height), text + " +")) value += step;
    return Mathf.Clamp(value, min, max);
}

// Тап по полосе выставляет значение.
private float Slider(Rect r, float value, float min, float max)
{
    GUI.Box(r, "");
    float t = max > min ? Mathf.Clamp01((value - min) / (max - min)) : 0f;
    GUI.Box(new Rect(r.x, r.y, r.width * t, r.height), "");
    var e = Event.current;
    if (e != null && e.type == EventType.MouseUp && r.Contains(e.mousePosition))
    {
        e.Use();
        float nt = Mathf.Clamp01((e.mousePosition.x - r.x) / r.width);
        return min + nt * (max - min);
    }
    return value;
}

private void Panel(Rect r, string title) { GUI.Box(r, title); }

private void Bar(Rect r, float t, string text)
{
    GUI.Box(r, text);
    GUI.Box(new Rect(r.x, r.y, r.width * Mathf.Clamp01(t), r.height), "");
}

private void Text_(Rect r, string text) { GUI.Label(r, text); }
""".trimIndent()
    )

    private val findGame = Snippet(
        title = "Найти сцену и игрока",
        hint = "GamePlayScr + индекс игрока. Вызывайте по кнопке, а не в Load(): сцена ещё не загружена.",
        code = """
// ===== Поиск игровых объектов =====
private GamePlayScr FindGame()
{
    return UnityEngine.Object.FindFirstObjectByType<GamePlayScr>();
}

// Индекс игрока в массивах Ctrs_*.
private int FindPlayer(GamePlayScr game)
{
    var flags = game.Ctrs_isPlayer;
    for (int i = 0; i < flags.Length; i++)
        if (flags[i]) return i;
    return -1;
}
""".trimIndent()
    )

    private val economy = Snippet(
        title = "Экономика: золото / провизия / рекруты",
        hint = "Проверенные индексы для этой версии игры: 0, 1, 2.",
        code = """
// ===== Экономика (проверено на билде 6000.3.23f1) =====
private const int IDX_GOLD = 0;
private const int IDX_PROVISION = 1;
private const int IDX_RECRUITS = 2;

private int ReadValue(GamePlayScr game, int player, int index)
{
    return game._Data.Ctrs_Int_Variables[player][index];
}

private void AddValue(GamePlayScr game, int player, int index, int delta)
{
    var vars = game._Data.Ctrs_Int_Variables[player];
    vars[index] = vars[index] + delta;
}
""".trimIndent()
    )

    private val logger = Snippet(
        title = "Логгер BepInEx",
        hint = "Debug.Log не виден при UnityLogListening=false — пишите через этот логгер.",
        code = """
// ===== Логгер (пишет в BepInEx/LogOutput.log) =====
private static readonly BepInEx.Logging.ManualLogSource Log =
    BepInEx.Logging.Logger.CreateLogSource("MyMod");
""".trimIndent()
    )

    private val harmony = Snippet(
        title = "Harmony: патч метода игры",
        hint = "Вставьте в namespace. В Load() вызовите new Harmony(\"com.example.mymod\").PatchAll().",
        code = """
// ===== Harmony-патч =====
[HarmonyLib.HarmonyPatch(typeof(GamePlayScr), "Flag_Do_Return")]
public static class FlagPatch
{
    // __0 — первый аргумент, __result — возвращаемое значение.
    static void Postfix(int __0, ref UnityEngine.Sprite __result)
    {
        // if (__0 == 5) __result = ...;
    }
}
""".trimIndent()
    )

    private val overlay = Snippet(
        title = "Свой MonoBehaviour (Overlay)",
        hint = "Вставьте в namespace. В Load(): AddComponent<MyOverlay>().",
        code = """
// ===== Свой компонент с OnGUI/Update =====
public class MyOverlay : UnityEngine.MonoBehaviour
{
    // Конструктор (IntPtr) обязателен для инжектированных типов.
    public MyOverlay(System.IntPtr ptr) : base(ptr) { }

    private void Awake() { }

    private void Update() { }

    private void OnGUI()
    {
        // UIBegin();
        // GUI.Box(R(20f, 20f, 300f, 120f), "Мой мод");
    }
}
""".trimIndent()
    )

    // ---------------- RedUI ----------------

    private val redUiLib = Snippet(
        title = "RedUI: добавить / обновить библиотеку",
        hint = "UI-фреймворк: окна, вкладки, свитчи, слайдеры с перетаскиванием, выпадающие списки, " +
            "поле ввода с клавиатурой, прокрутка, диалоги, уведомления, графики, темы. " +
            "Добавляется в КОНЕЦ файла (+ using RedModUI;). Если уже есть — обновится до версии из приложения. " +
            "Файл не должен использовать file-scoped namespace (namespace X;).",
        code = "// библиотека RedUI (~1800 строк) — справка: docs/MODDING.md, раздел 11",
        isLibrary = true
    )

    private val redUiWindow = Snippet(
        title = "RedUI: окно с вкладками + кнопка-лаунчер",
        hint = "Внутрь класса MonoBehaviour вместо своего OnGUI. Плавающую кнопку можно таскать.",
        needsRedUi = true,
        code = """
// ===== RedUI: окно с вкладками (внутрь класса MonoBehaviour) =====
private Vector2 _fab = new Vector2(60f, 600f);
private readonly WindowState _win = new WindowState("Мой мод", 300f, 80f, 560f, 460f);
private int _tab;
private bool _enabled;
private float _power = 1f;
private static readonly string[] TabNames = { "Главная", "Настройки" };

private void OnGUI()
{
    RedUI.Begin();

    if (RedUI.FloatingButton(ref _fab, "MOD"))
        _win.Open = !_win.Open;

    if (RedUI.Window(_win))
    {
        var c = _win.Content;
        _tab = RedUI.Tabs(new Rect(c.x, c.y, c.width, 40f), _tab, TabNames);
        var L = new UILayout(new Rect(c.x, c.y + 52f, c.width, c.height - 52f), 10f);

        if (_tab == 0)
        {
            _enabled = RedUI.Switch(L.Next(40f), "Включено", _enabled);
            if (RedUI.Button(L.Next(48f), "Сделать что-то", ButtonKind.Primary))
                RedUI.Toast("Готово!");
        }
        else
        {
            _power = RedUI.Slider(L.Next(52f), _power, 0f, 10f, "Сила", "0.0");
        }
    }

    RedUI.End();
}
""".trimIndent()
    )

    private val redUiList = Snippet(
        title = "RedUI: список с прокруткой",
        hint = "Внутрь класса. Вызывайте DrawList(area) между RedUI.Begin() и RedUI.End(). Листается пальцем, с инерцией.",
        needsRedUi = true,
        code = """
// ===== RedUI: прокручиваемый список =====
private readonly ScrollState _listScroll = new ScrollState();

private void DrawList(Rect area)
{
    int count = 50;
    float rowH = 46f, gap = 6f;
    var content = RedUI.BeginScroll(_listScroll, area, count * (rowH + gap));
    for (int i = 0; i < count; i++)
    {
        var r = new Rect(content.x, content.y + i * (rowH + gap), content.width, rowH);
        RedUI.RoundRect(r, RedUI.T.Radius, RedUI.T.PanelAlt);
        RedUI.Text(new Rect(r.x + 12f, r.y, r.width - 130f, r.height), "Элемент " + (i + 1));
        if (RedUI.Button(new Rect(r.xMax - 112f, r.y + 5f, 106f, r.height - 10f), "Открыть"))
            RedUI.Toast("Элемент " + (i + 1));
    }
    RedUI.EndScroll(_listScroll);
}
""".trimIndent()
    )

    private val redUiEconomy = Snippet(
        title = "RedUI: окно экономики (золото / провизия / рекруты)",
        hint = "Внутрь класса MonoBehaviour вместо OnGUI. Рабочий пример с данными игры.",
        needsRedUi = true,
        code = """
// ===== RedUI: окно экономики =====
private Vector2 _ecoFab = new Vector2(60f, 520f);
private readonly WindowState _eco = new WindowState("Экономика", 320f, 90f, 540f, 330f);
private int _ecoStepIdx = 1;
private static readonly string[] EcoNames = { "Золото", "Провизия", "Рекруты" };
private static readonly string[] EcoSteps = { "100", "1 000", "10 000" };
private static readonly int[] EcoStepValues = { 100, 1000, 10000 };

private void OnGUI()
{
    RedUI.Begin();
    if (RedUI.FloatingButton(ref _ecoFab, "ECO")) _eco.Open = !_eco.Open;

    if (RedUI.Window(_eco))
    {
        var L = new UILayout(_eco.Content, 10f);
        var game = UnityEngine.Object.FindFirstObjectByType<GamePlayScr>();
        int player = -1;
        if (game != null)
        {
            var flags = game.Ctrs_isPlayer;
            for (int i = 0; i < flags.Length; i++) if (flags[i]) { player = i; break; }
        }

        if (player < 0)
        {
            RedUI.Hint(L.Next(60f), "Начните или загрузите партию — игрок не найден.");
        }
        else
        {
            var vars = game._Data.Ctrs_Int_Variables[player];
            int step = EcoStepValues[_ecoStepIdx];
            for (int k = 0; k < 3; k++)
            {
                var row = L.RowWeighted(44f, 1.2f, 1f, 0.6f, 0.6f);
                RedUI.Text(row[0], EcoNames[k], 0f, RedUI.T.TextDim);
                RedUI.Text(row[1], RedUI.Num(vars[k]), 0f, RedUI.T.Accent, Align.Right);
                if (RedUI.Button(row[2], "−")) vars[k] = vars[k] - step;
                if (RedUI.Button(row[3], "+", ButtonKind.Primary)) vars[k] = vars[k] + step;
            }
            _ecoStepIdx = RedUI.Segmented(L.Next(40f), _ecoStepIdx, EcoSteps);
        }
    }
    RedUI.End();
}
""".trimIndent()
    )

    private val redUiDialogs = Snippet(
        title = "RedUI: диалог, подтверждение, уведомление",
        hint = "Строки для любого места кода (обычно — по нажатию кнопки).",
        needsRedUi = true,
        code = """
// ===== RedUI: диалоги и уведомления =====
RedUI.Toast("Сохранено");                                  // уведомление сверху
RedUI.Toast("Ошибка!", RedUI.T.Danger, 4f);                // цвет и длительность
RedUI.Confirm("Удалить?", "Это нельзя отменить.", () => { /* да */ });
RedUI.ShowDialog("Выбор", "Что сделать?", new[] { "Отмена", "Мир", "Война" }, i =>
{
    // i — индекс кнопки, -1 — тап мимо окна
});
""".trimIndent()
    )

    private val redUiCustom = Snippet(
        title = "RedUI: свой виджет",
        hint = "Шаблон собственного элемента: ID, нажатия, анимация, рисование только в Repaint.",
        needsRedUi = true,
        code = """
// ===== RedUI: свой виджет =====
// Карточка, которая подсвечивается при нажатии и возвращает true по тапу.
private bool InfoCard(Rect r, string title, string subtitle)
{
    int id = RedUI.NextId();                   // ID всегда, даже если не рисуем
    var hit = RedUI.Interact(id, r);           // Inside / Held / Pressed / Clicked / Active
    if (RedUI.IsRepaint)
    {
        float p = RedUI.Anim(id, hit.Held ? 1f : 0f, 25f);
        RedUI.Shadow(r);
        RedUI.Card(r, RedUI.Shade(RedUI.T.PanelAlt, 0.08f * p), RedUI.T.Border);
        RedUI.Fill(new Rect(r.x, r.y + 8f, 4f, r.height - 16f), RedUI.T.Accent);
        RedUI.Text(new Rect(r.x + 16f, r.y + 6f, r.width - 24f, 28f), title, RedUI.T.FontSize + 2f);
        RedUI.Text(new Rect(r.x + 16f, r.y + 34f, r.width - 24f, 22f), subtitle, RedUI.T.SmallFont, RedUI.T.TextDim);
    }
    return hit.Clicked;
}
""".trimIndent()
    )

    private val redUiInput = Snippet(
        title = "RedUI: блокировка ввода игры (Harmony)",
        hint = "В Load() плагина. Пока палец на окне мода, кнопки игры, карта и камера не реагируют.",
        needsRedUi = true,
        code = """
// В Load(): тапы по UI мода не уходят в игру (EventSystem, CameraScr, ClickOnScr).
RedUI.InstallInputBlock("com.example.mymod.input");
""".trimIndent()
    )

    val ALL: List<Snippet> = listOf(
        redUiLib, redUiWindow, redUiList, redUiEconomy, redUiDialogs, redUiCustom, redUiInput,
        uiKit, findGame, economy, logger, harmony, overlay
    )
}
