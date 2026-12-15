using System.Net;
using System.Text;
using System.Text.Json;
using Microsoft.CodeAnalysis;
using Microsoft.CodeAnalysis.CSharp;

// ---------------------------------------------------------------------------
// CLI-режим:  dotnet run -- compile --in Mod.cs --out Mod.dll [--ref A.dll]...
// Сервер:     dotnet run -- serve --port 5005
// ---------------------------------------------------------------------------

if (args.Length > 0 && args[0] == "compile")
{
    return RunCli(args);
}

var builder = WebApplication.CreateBuilder(args);
var port = 5005;
var serveIdx = Array.IndexOf(args, "serve");
if (serveIdx >= 0)
{
    var pIdx = Array.IndexOf(args, "--port");
    if (pIdx >= 0 && pIdx + 1 < args.Length && int.TryParse(args[pIdx + 1], out var p)) port = p;
}
builder.WebHost.UseUrls($"http://0.0.0.0:{port}");
var app = builder.Build();

app.MapGet("/health", () => Results.Json(new
{
    ok = true,
    engine = "Roslyn",
    version = "0.1.0"
}));

app.MapPost("/compile", async (HttpRequest request) =>
{
    try
    {
        using var doc = await JsonDocument.ParseAsync(request.Body);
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
                    // игнорируем битую сборку, Roslyn сообщит об ошибках позже
                }
            }
        }

        // Для IL2CPP-модов ядром служит Il2Cppmscorlib (как у BepInEx/Il2CppInterop),
        // а не System.Private.CoreLib компилятора — иначе DLL требует .NET 8.
        var refs = new List<MetadataReference>(CoreReferencesFor(userRefs));
        refs.AddRange(userRefs);

        var (ok, dll, messages) = Compile(assemblyName, source, refs);
        return Results.Json(new
        {
            ok,
            dllBase64 = ok && dll != null ? Convert.ToBase64String(dll) : "",
            messages
        });
    }
    catch (Exception ex)
    {
        return Results.Json(new
        {
            ok = false,
            dllBase64 = "",
            messages = new[] { "Server error: " + ex.Message }
        });
    }
});

app.Run();
return 0;

// ---------------------------------------------------------------------------

static int RunCli(string[] args)
{
    string? input = null, output = null, asmName = null;
    var refPaths = new List<string>();

    for (var i = 1; i < args.Length; i++)
    {
        switch (args[i])
        {
            case "--in": input = args[++i]; break;
            case "--out": output = args[++i]; break;
            case "--name": asmName = args[++i]; break;
            case "--ref": refPaths.Add(args[++i]); break;
        }
    }

    if (input == null || output == null)
    {
        Console.Error.WriteLine("Usage: compile --in <file.cs> --out <file.dll> [--name Asm] [--ref S.dll]...");
        return 2;
    }

    var source = File.ReadAllText(input);
    var userRefs = refPaths.Where(File.Exists)
        .Select(r => (MetadataReference)MetadataReference.CreateFromFile(r))
        .ToList();
    var refs = new List<MetadataReference>(CoreReferencesFor(userRefs));
    refs.AddRange(userRefs);

    var name = asmName ?? Path.GetFileNameWithoutExtension(output);
    var (ok, dll, messages) = Compile(name, source, refs);

    foreach (var m in messages)
        Console.WriteLine(m);

    if (!ok || dll == null)
    {
        Console.Error.WriteLine("Compile FAILED");
        return 1;
    }

    File.WriteAllBytes(output, dll);
    Console.WriteLine($"OK -> {output} ({dll.Length} bytes)");
    return 0;
}

// Если в ссылках есть Il2Cppmscorlib, это IL2CPP-мод. Interop-сборки Unity/BepInEx
// собраны под .NET 6, поэтому и ядро берём net6.0: DLL не будет требовать .NET 8
// и загрузится в BepInEx (.NET 6/10).
static IEnumerable<MetadataReference> CoreReferencesFor(IEnumerable<MetadataReference> userRefs)
{
    var hasIl2CppCorlib = userRefs.Any(r =>
        (r.Display ?? "").EndsWith("Il2Cppmscorlib.dll", StringComparison.OrdinalIgnoreCase));
    return hasIl2CppCorlib
        ? Basic.Reference.Assemblies.Net60.References.All
        : CoreReferences();
}

static IEnumerable<MetadataReference> CoreReferences()
{
    var tpa = (string?)AppContext.GetData("TRUSTED_PLATFORM_ASSEMBLIES") ?? "";
    var wanted = new HashSet<string>(StringComparer.OrdinalIgnoreCase)
    {
        "System.Private.CoreLib.dll",
        "System.Runtime.dll",
        "netstandard.dll",
        "System.Collections.dll",
        "System.Linq.dll",
        "System.Console.dll",
        "System.Runtime.Extensions.dll",
        "System.Text.RegularExpressions.dll",
        "System.Threading.dll",
        "System.Threading.Tasks.dll"
    };

    foreach (var path in tpa.Split(Path.PathSeparator))
    {
        if (string.IsNullOrWhiteSpace(path)) continue;
        if (wanted.Contains(Path.GetFileName(path)))
            yield return MetadataReference.CreateFromFile(path);
    }
}

static (bool ok, byte[]? dll, List<string> messages) Compile(
    string assemblyName,
    string source,
    List<MetadataReference> refs)
{
    var tree = CSharpSyntaxTree.ParseText(source);
    var options = new CSharpCompilationOptions(
        OutputKind.DynamicallyLinkedLibrary,
        optimizationLevel: OptimizationLevel.Release,
        allowUnsafe: true);
    var compilation = CSharpCompilation.Create(assemblyName, new[] { tree }, refs, options);

    using var ms = new MemoryStream();
    var result = compilation.Emit(ms);
    var messages = new List<string>();

    if (!result.Success)
    {
        foreach (var d in result.Diagnostics.Where(d => d.Severity == DiagnosticSeverity.Error))
        {
            var pos = d.Location.GetLineSpan().StartLinePosition;
            messages.Add($"{d.Id}: {d.GetMessage()} [line {pos.Line + 1}, col {pos.Character + 1}]");
        }
        return (false, null, messages);
    }

    foreach (var d in result.Diagnostics.Where(d => d.Severity == DiagnosticSeverity.Warning))
    {
        // CS1701 — безобидное "assuming assembly reference System.Runtime 6.0
        // matches 8.0" от interop-сборок Unity/BepInEx. Не засоряем вывод.
        if (d.Id == "CS1701") continue;
        messages.Add($"warning {d.Id}: {d.GetMessage()}");
    }

    return (true, ms.ToArray(), messages);
}
