// HelloOurEmpire — минимальный тестовый мод для Our Empire Remake.
//
// Что делает: при загрузке пишет сообщение в лог BepInEx и в лог Unity,
// проверяет, что видит реальные типы игры (Country) и Unity API.
// Ничего в игре не меняет — безопасен для первой проверки загрузчика.
//
// Сборка: это обычный плагин BepInEx 6 (IL2CPP).
// Положить HelloOurEmpire.dll в BepInEx/plugins и запустить игру через загрузчик.

using BepInEx;
using BepInEx.Unity.IL2CPP;
using UnityEngine;

namespace HelloOurEmpire
{
    [BepInPlugin("com.redmod.hello", "Hello Our Empire", "1.0.0")]
    public class HelloMod : BasePlugin
    {
        public override void Load()
        {
            Log.LogInfo("[HelloOurEmpire] plugin loaded");
            Debug.Log("[HelloOurEmpire] plugin loaded");

            // Проверяем, что interop-сборки игры подключились и тип игры доступен.
            var countryType = typeof(Country);
            Log.LogInfo("[HelloOurEmpire] game type: " + countryType.FullName);
            Debug.Log("[HelloOurEmpire] game type: " + countryType.FullName);

            // Проверяем Unity API.
            Log.LogInfo("[HelloOurEmpire] platform " + Application.platform +
                        ", screen " + Screen.width + "x" + Screen.height);
            Debug.Log("[HelloOurEmpire] platform " + Application.platform +
                      ", screen " + Screen.width + "x" + Screen.height);

            Log.LogInfo("[HelloOurEmpire] OK — если видишь это в логе, мод работает");
            Debug.Log("[HelloOurEmpire] OK — если видишь это в логе, мод работает");
        }
    }
}
