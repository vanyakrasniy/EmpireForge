// EconomyEditor — плавающая панель редактирования экономики страны
// для Our Empire Remake (BepInEx 6 / IL2CPP).
//
// Открытие: в игре слева сверху появляется кнопка "MOD". Тап — открыть/закрыть.
// Всё управление кнопками, клавиатура не нужна.
//
// Мод читает те же массивы, что игра (Data_Game.Ctrs_Int_Variables /
// Ctrs_Float_Variables), и ищет в них золото/провизию/рекрутов, сравнивая
// значения с текстом верхней панели игры.
//
// ВАЖНО: в этом билде Unity из IMGUI вырезаны GUI.Button и почти весь GUILayout,
// поэтому кнопки нарисованы через GUI.Box + Event (тап по прямоугольнику).

using System;
using BepInEx;
using BepInEx.Logging;
using BepInEx.Unity.IL2CPP;
using UnityEngine;
using UnityEngine.UI;

namespace EconomyEditor
{
    [BepInPlugin("com.redmod.economy", "Economy Editor", "1.0.0")]
    public class EconomyPlugin : BasePlugin
    {
        public override void Load()
        {
            Log.LogInfo("[EconomyEditor] plugin loaded");

            // Отдельно проверяем инъекцию типа: если она не работает,
            // это будет видно в логе одной строкой.
            try
            {
                Il2CppInterop.Runtime.Injection.ClassInjector
                    .RegisterTypeInIl2Cpp<EconomyOverlay>();
                Log.LogInfo("[EconomyEditor] ClassInjector OK");
            }
            catch (Exception e)
            {
                Log.LogError("[EconomyEditor] ClassInjector FAILED: " + e);
            }

            try
            {
                var ui = AddComponent<EconomyOverlay>();
                Log.LogInfo("[EconomyEditor] overlay added: " + (ui != null));
            }
            catch (Exception e)
            {
                Log.LogError("[EconomyEditor] overlay failed: " + e);
            }
        }
    }

    public class EconomyOverlay : MonoBehaviour
    {
        private static readonly ManualLogSource Logger =
            BepInEx.Logging.Logger.CreateLogSource("EconomyEditor");

        // Виртуальная сетка 1280x620, масштабируется под экран.
        private const float BaseW = 1280f;
        private const float BaseH = 620f;
        private const float PanelW = 780f;
        private const float PanelH = 560f;

        private bool _open;
        private string _status = "press Scan";

        private GamePlayScr _game;
        private Data_Game _data;
        private int _player = -1;

        private int _goldIdx = -1, _provIdx = -1, _recIdx = -1;
        private bool _goldFloat, _provFloat, _recFloat;
        private string _goldText = "", _provText = "", _recText = "";

        private float _scale = 1f;
        private float _offX, _offY;

        public EconomyOverlay(IntPtr ptr) : base(ptr) { }

        private bool _loggedAwake;
        private bool _loggedGui;

        private void Awake()
        {
            if (_loggedAwake) return;
            _loggedAwake = true;
            Logger.LogInfo("[EconomyEditor] Awake called (component alive)");
        }

        private void OnGUI()
        {
            try
            {
                if (!_loggedGui)
                {
                    _loggedGui = true;
                    Logger.LogInfo("[EconomyEditor] first OnGUI, screen "
                        + Screen.width + "x" + Screen.height);
                }
                // Вписываем базовую сетку в экран с сохранением пропорций.
                _scale = Mathf.Min(Screen.width / BaseW, Screen.height / BaseH);
                if (_scale <= 0.01f) _scale = 1f;
                _offX = (Screen.width - BaseW * _scale) * 0.5f;
                _offY = (Screen.height - BaseH * _scale) * 0.5f;

                if (Button(R(12f, 90f, 110f, 52f), "MOD"))
                {
                    _open = !_open;
                    if (_open) Scan();
                }

                if (!_open) return;

                var panel = R((BaseW - PanelW) * 0.5f, (BaseH - PanelH) * 0.5f, PanelW, PanelH);
                GUI.Box(panel, "Economy Editor");

                float bx = panel.x + S(20f);
                float by = panel.y + S(34f);

                if (Button(new Rect(bx, by, S(150f), S(46f)), "Close")) _open = false;
                if (Button(new Rect(bx + S(160f), by, S(150f), S(46f)), "Scan")) Scan();
                if (Button(new Rect(bx + S(320f), by, S(150f), S(46f)), "Log all")) DumpValues();
                if (Button(new Rect(bx + S(480f), by, S(170f), S(46f)), "Flag probe")) FlagProbe();

                by += S(58f);
                GUI.Label(new Rect(bx, by, panel.width - S(40f), S(48f)), _status);
                by += S(58f);

                if (_data == null || _player < 0)
                {
                    GUI.Label(new Rect(bx, by, panel.width - S(40f), S(80f)),
                        "Game data not found. Load a save, then press Scan.");
                    return;
                }

                DrawResource("Gold", ref _goldIdx, ref _goldFloat, bx, ref by);
                DrawResource("Provision", ref _provIdx, ref _provFloat, bx, ref by);
                DrawResource("Recruits", ref _recIdx, ref _recFloat, bx, ref by);

                GUI.Label(new Rect(bx, by, panel.width - S(40f), S(40f)),
                    "Wrong value? Use Idx buttons, or Log all and send the BepInEx log.");
            }
            catch (Exception e)
            {
                _status = "UI error: " + e.Message;
                Logger.LogError("[EconomyEditor] ongui: " + e);
            }
        }

        private void DrawResource(string name, ref int idx, ref bool isFloat,
            float bx, ref float by)
        {
            var ints = _data.Ctrs_Int_Variables;
            var floats = _data.Ctrs_Float_Variables;
            int len = 0;
            if (!isFloat)
            {
                if (ints == null || _player >= ints.Length) return;
                len = ints[_player].Length;
            }
            else
            {
                if (floats == null || _player >= floats.Length) return;
                len = floats[_player].Length;
            }

            if (idx >= len) idx = -1;

            string value = idx >= 0 ? CurrentValue(isFloat, idx).ToString() : "?";
            GUI.Label(new Rect(bx, by, S(360f), S(30f)), name + ": " + value + "  (idx " + idx + ")");

            float ix = bx + S(370f);
            if (Button(new Rect(ix, by, S(86f), S(30f)), "Idx-10")) idx = Mathf.Max(0, idx - 10);
            if (Button(new Rect(ix + S(92f), by, S(76f), S(30f)), "Idx-1")) idx = Mathf.Max(0, idx - 1);
            if (Button(new Rect(ix + S(174f), by, S(76f), S(30f)), "Idx+1")) idx = Mathf.Min(len - 1, idx + 1);
            if (Button(new Rect(ix + S(256f), by, S(86f), S(30f)), "Idx+10")) idx = Mathf.Min(len - 1, idx + 10);

            by += S(34f);

            float ax = bx;
            if (Button(new Rect(ax, by, S(108f), S(38f)), "-10000")) Change(ref idx, isFloat, -10000);
            if (Button(new Rect(ax + S(114f), by, S(108f), S(38f)), "-1000")) Change(ref idx, isFloat, -1000);
            if (Button(new Rect(ax + S(228f), by, S(108f), S(38f)), "-100")) Change(ref idx, isFloat, -100);
            if (Button(new Rect(ax + S(342f), by, S(108f), S(38f)), "+100")) Change(ref idx, isFloat, 100);
            if (Button(new Rect(ax + S(456f), by, S(108f), S(38f)), "+1000")) Change(ref idx, isFloat, 1000);
            if (Button(new Rect(ax + S(570f), by, S(108f), S(38f)), "+10000")) Change(ref idx, isFloat, 10000);

            by += S(52f);
        }

        private void FlagProbe()
        {
            try
            {
                if (_game == null || _player < 0)
                {
                    _status = "Scan first";
                    return;
                }

                var ids = _game.Ctrs_ID_Of_Flag;
                int flagId = (ids != null && _player < ids.Length) ? ids[_player] : -1;
                Logger.LogInfo("[EconomyEditor] flag probe: player=" + _player
                    + " flagId=" + flagId);

                var sp = _game.Flag_Do_Return(flagId);
                if (sp == null)
                {
                    _status = "flag sprite is null";
                    Logger.LogInfo("[EconomyEditor] Flag_Do_Return returned null");
                    return;
                }

                var r = sp.rect;
                var tex = sp.texture;
                Logger.LogInfo("[EconomyEditor] sprite rect=" + r.x + "," + r.y
                    + " " + r.width + "x" + r.height
                    + "  tex=" + (tex == null ? "null"
                        : tex.name + " " + tex.width + "x" + tex.height
                          + " fmt=" + tex.format.ToString()
                          + " readable=" + tex.isReadable.ToString()));

                if (tex == null)
                {
                    _status = "flag texture is null";
                    return;
                }

                if (!tex.isReadable)
                {
                    _status = "flag texture is NOT readable";
                    Logger.LogInfo("[EconomyEditor] texture not readable -> pixels cannot be written");
                    return;
                }

                int x = (int)r.x;
                int y = (int)r.y;
                int w = tex.width;
                int h = tex.height;
                bool atlas = !(x == 0 && y == 0 && r.width == w && r.height == h);
                Logger.LogInfo("[EconomyEditor] atlas=" + atlas + " rect=" + r.width + "x" + r.height
                    + " tex=" + w + "x" + h);

                if (atlas)
                {
                    _status = "flag lives in an atlas - skipping paint";
                    Logger.LogInfo("[EconomyEditor] atlas detected, paint skipped");
                    return;
                }

                var px = new Color32[w * h];
                for (int i = 0; i < px.Length; i++)
                    px[i] = new Color32(255, 0, 255, 255);

                tex.SetPixels32(px);
                tex.Apply();

                _status = "flag painted magenta (restart to restore)";
                Logger.LogInfo("[EconomyEditor] full texture painted -> OK");
            }
            catch (Exception e)
            {
                _status = "flag probe error: " + e.Message;
                Logger.LogError("[EconomyEditor] flag probe: " + e);
            }
        }

        private void Change(ref int idx, bool isFloat, int delta)
        {
            if (idx < 0)
            {
                _status = "Pick an index (Idx buttons) or press Scan";
                return;
            }
            try
            {
                long v = CurrentValue(isFloat, idx) + delta;
                if (v < 0) v = 0;
                SetValue(isFloat, idx, v);
                _status = "Set idx " + idx + " = " + v;
            }
            catch (Exception e)
            {
                _status = "Set error: " + e.Message;
                Logger.LogError("[EconomyEditor] set: " + e);
            }
        }

        private long CurrentValue(bool isFloat, int idx)
        {
            if (isFloat) return (long)Math.Round(_data.Ctrs_Float_Variables[_player][idx]);
            return _data.Ctrs_Int_Variables[_player][idx];
        }

        private void SetValue(bool isFloat, int idx, long value)
        {
            if (isFloat) _data.Ctrs_Float_Variables[_player][idx] = value;
            else _data.Ctrs_Int_Variables[_player][idx] = (int)value;
            RefreshUiTexts();
        }

        // Игра обычно обновляет текст сама, но так изменение видно сразу.
        private void RefreshUiTexts()
        {
            try
            {
                if (_game == null) return;
                if (_goldIdx >= 0 && _game.MUI_P_Bar_Gold_Txt != null)
                    _game.MUI_P_Bar_Gold_Txt.text = CurrentValue(_goldFloat, _goldIdx).ToString();
                if (_provIdx >= 0 && _game.MUI_P_Bar_Provision_Txt != null)
                    _game.MUI_P_Bar_Provision_Txt.text = CurrentValue(_provFloat, _provIdx).ToString();
                if (_recIdx >= 0 && _game.MUI_P_Bar_Recruits_Txt != null)
                    _game.MUI_P_Bar_Recruits_Txt.text = CurrentValue(_recFloat, _recIdx).ToString();
            }
            catch
            {
                // отображение не критично
            }
        }

        private void Scan()
        {
            try
            {
                _status = "Scanning...";
                _goldIdx = _provIdx = _recIdx = -1;
                _goldFloat = _provFloat = _recFloat = false;

                _game = UnityEngine.Object.FindFirstObjectByType<GamePlayScr>();
                if (_game == null)
                {
                    _status = "GamePlayScr not found (are you in a game?)";
                    return;
                }

                _data = _game._Data;
                if (_data == null)
                {
                    _status = "_Data == null";
                    return;
                }

                _player = -1;
                var flags = _game.Ctrs_isPlayer;
                if (flags != null)
                {
                    for (int i = 0; i < flags.Length; i++)
                    {
                        if (flags[i]) { _player = i; break; }
                    }
                }
                if (_player < 0)
                {
                    _status = "player country not found";
                    return;
                }

                _goldText = ReadText(_game.MUI_P_Bar_Gold_Txt);
                _provText = ReadText(_game.MUI_P_Bar_Provision_Txt);
                _recText = ReadText(_game.MUI_P_Bar_Recruits_Txt);

                long gold = ParseAmount(_goldText);
                long prov = ParseAmount(_provText);
                long rec = ParseAmount(_recText);

                _goldIdx = FindValue(gold, out _goldFloat);
                _provIdx = FindValue(prov, out _provFloat);
                _recIdx = FindValue(rec, out _recFloat);

                _status = "player " + _player + " | G " + gold + "/" + _goldIdx
                    + " | P " + prov + "/" + _provIdx + " | R " + rec + "/" + _recIdx;

                Logger.LogInfo("[EconomyEditor] " + _status);
                Logger.LogInfo("[EconomyEditor] raw texts: gold='" + _goldText
                    + "' provision='" + _provText + "' recruits='" + _recText + "'");
            }
            catch (Exception e)
            {
                _status = "Scan error: " + e.Message;
                Logger.LogError("[EconomyEditor] scan: " + e);
            }
        }

        private int FindValue(long value, out bool isFloat)
        {
            isFloat = false;
            if (value < 0) return -1;

            var ints = _data.Ctrs_Int_Variables;
            if (ints != null && _player < ints.Length)
            {
                var arr = ints[_player];
                for (int i = 0; i < arr.Length; i++)
                {
                    if (arr[i] == value) return i;
                }
            }

            var floats = _data.Ctrs_Float_Variables;
            if (floats != null && _player < floats.Length)
            {
                var arr = floats[_player];
                for (int i = 0; i < arr.Length; i++)
                {
                    if ((long)Math.Round(arr[i]) == value)
                    {
                        isFloat = true;
                        return i;
                    }
                }
            }
            return -1;
        }

        private string ReadText(Text text)
        {
            if (text == null) return "";
            var s = text.text;
            return s == null ? "" : s;
        }

        // Берёт первое число: "1 234" -> 1234, "1,234 (+5)" -> 1234.
        // Если числа нет, вернёт -1.
        private long ParseAmount(string s)
        {
            if (string.IsNullOrEmpty(s)) return -1;
            long value = 0;
            bool any = false;
            foreach (char c in s)
            {
                if (c >= '0' && c <= '9')
                {
                    value = value * 10 + (c - '0');
                    any = true;
                    if (value > 2_000_000_000L) break;
                }
                else if (any)
                {
                    // разделители тысяч пропускаем, на остальном заканчиваем
                    if (c == ' ' || c == ',' || c == '.' || c == '\'' || c == '\u00A0')
                        continue;
                    break;
                }
            }
            return any ? value : -1;
        }

        private void DumpValues()
        {
            try
            {
                if (_data == null || _player < 0)
                {
                    _status = "Scan first";
                    return;
                }

                var sb = new System.Text.StringBuilder();
                sb.Append("[EconomyEditor] player=").Append(_player).Append('\n');

                var ints = _data.Ctrs_Int_Variables;
                if (ints != null && _player < ints.Length)
                {
                    var arr = ints[_player];
                    sb.Append("INT len=").Append(arr.Length).Append('\n');
                    int n = Math.Min(arr.Length, 300);
                    for (int i = 0; i < n; i++)
                        sb.Append(i).Append('=').Append(arr[i]).Append(i % 10 == 9 ? '\n' : ' ');
                }

                var floats = _data.Ctrs_Float_Variables;
                if (floats != null && _player < floats.Length)
                {
                    var arr = floats[_player];
                    sb.Append("\nFLOAT len=").Append(arr.Length).Append('\n');
                    int n = Math.Min(arr.Length, 300);
                    for (int i = 0; i < n; i++)
                        sb.Append(i).Append('=').Append(arr[i]).Append(i % 10 == 9 ? '\n' : ' ');
                }

                Logger.LogInfo(sb.ToString());
                _status = "Values written to BepInEx log";
            }
            catch (Exception e)
            {
                _status = "Log error: " + e.Message;
            }
        }

        // --- helpers -------------------------------------------------------

        private float S(float v) => v * _scale;

        private Rect R(float x, float y, float w, float h) =>
            new Rect(_offX + S(x), _offY + S(y), S(w), S(h));

        // GUI.Button в этой игре вырезан, поэтому рисуем Box и ловим тап.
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
