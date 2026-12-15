using System.Text.Json;
using Microsoft.CodeAnalysis;
using Microsoft.CodeAnalysis.CSharp;
using Microsoft.JSInterop;

namespace RedModCompiler;

public static class CompilerBridge
{
    // Ссылки, зарегистрированные один раз на сессию страницы. В WASM повторная
    // передача ~20 МБ base64 на каждую компиляцию — это медленно и рискованно,
    // поэтому Kotlin присылает их только при изменении набора файлов.
    private static List<MetadataReference>? _cachedRefs;

    [JSInvokable]
    public static string SetReferences(string requestJson)
    {
        try
        {
            using var doc = JsonDocument.Parse(requestJson);
            var root = doc.RootElement;
            var list = new List<MetadataReference>();

            if (root.TryGetProperty("refs", out var refsEl) && refsEl.ValueKind == JsonValueKind.Array)
            {
                foreach (var item in refsEl.EnumerateArray())
                {
                    var name = item.TryGetProperty("name", out var n) ? n.GetString() : null;
                    var b64 = item.TryGetProperty("base64", out var b) ? b.GetString() : null;
                    if (string.IsNullOrEmpty(b64)) continue;
                    try
                    {
                        var bytes = Convert.FromBase64String(b64);
                        list.Add(MetadataReference.CreateFromImage(bytes, filePath: name ?? "ref.dll"));
                    }
                    catch
                    {
                        // пропускаем битую reference-сборку
                    }
                }
            }

            _cachedRefs = list;
            return JsonSerializer.Serialize(new { ok = true, count = list.Count });
        }
        catch (Exception ex)
        {
            return JsonSerializer.Serialize(new { ok = false, message = ex.Message });
        }
    }

    [JSInvokable]
    public static string Compile(string requestJson)
    {
        try
        {
            using var doc = JsonDocument.Parse(requestJson);
            var root = doc.RootElement;

            var assemblyName = root.TryGetProperty("assemblyName", out var an)
                ? (an.GetString() ?? "Mod")
                : "Mod";
            var source = root.TryGetProperty("source", out var s)
                ? (s.GetString() ?? "")
                : "";

            var userRefs = new List<MetadataReference>();

            if (root.TryGetProperty("refs", out var refsEl) && refsEl.ValueKind == JsonValueKind.Array)
            {
                foreach (var item in refsEl.EnumerateArray())
                {
                    var name = item.TryGetProperty("name", out var n) ? n.GetString() : null;
                    var b64 = item.TryGetProperty("base64", out var b) ? b.GetString() : null;
                    if (string.IsNullOrEmpty(b64)) continue;
                    try
                    {
                        var bytes = Convert.FromBase64String(b64);
                        userRefs.Add(MetadataReference.CreateFromImage(bytes, filePath: name ?? "ref.dll"));
                    }
                    catch
                    {
                        // пропускаем битые reference-сборки
                    }
                }
            }
            else if (_cachedRefs != null)
            {
                userRefs.AddRange(_cachedRefs);
            }

            // IL2CPP-мод: interop-сборки игры собраны под .NET 6, поэтому и ядро
            // берём net6.0 — иначе DLL требует .NET 8 и может не загрузиться в BepInEx.
            var isIl2Cpp = userRefs.Any(r =>
                (r.Display ?? "").EndsWith("Il2Cppmscorlib.dll", StringComparison.OrdinalIgnoreCase));

            var refs = new List<MetadataReference>();
            refs.AddRange(isIl2Cpp
                ? Basic.Reference.Assemblies.Net60.References.All
                : Basic.Reference.Assemblies.Net80.References.All);
            refs.AddRange(userRefs);

            var tree = CSharpSyntaxTree.ParseText(source);
            // В Blazor WASM один поток: Parallel.For внутри Roslyn бросает
            // "Cannot wait on monitors on this runtime". Отключаем concurrent build.
            var options = new CSharpCompilationOptions(
                OutputKind.DynamicallyLinkedLibrary,
                optimizationLevel: OptimizationLevel.Release,
                allowUnsafe: true,
                concurrentBuild: false);
            var compilation = CSharpCompilation.Create(assemblyName, new[] { tree }, refs, options);

            using var ms = new MemoryStream();
            var result = compilation.Emit(ms);
            var messages = new List<string>();

            if (!result.Success)
            {
                foreach (var d in result.Diagnostics.Where(x => x.Severity == DiagnosticSeverity.Error))
                {
                    var pos = d.Location.GetLineSpan().StartLinePosition;
                    messages.Add($"{d.Id}: {d.GetMessage()} [line {pos.Line + 1}, col {pos.Character + 1}]");
                }
                return JsonSerializer.Serialize(new { ok = false, dllBase64 = "", messages });
            }

            foreach (var d in result.Diagnostics.Where(x => x.Severity == DiagnosticSeverity.Warning))
            {
                // CS1701 — безобидное "assuming assembly reference System.Runtime 6.0
                // matches 8.0" от interop-сборок Unity/BepInEx. Не засоряем вывод.
                if (d.Id == "CS1701") continue;
                messages.Add($"warning {d.Id}: {d.GetMessage()}");
            }

            return JsonSerializer.Serialize(new
            {
                ok = true,
                dllBase64 = Convert.ToBase64String(ms.ToArray()),
                messages
            });
        }
        catch (Exception ex)
        {
            return JsonSerializer.Serialize(new
            {
                ok = false,
                dllBase64 = "",
                messages = new[] { "Compile exception: " + ex.Message }
            });
        }
    }
}
