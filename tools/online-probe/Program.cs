// Minimal runtime smoke test only. No media providers, outbound requests or user data.
if (args.Length != 1 || args[0].Length != 32 || args[0].Any(c => !Uri.IsHexDigit(c)))
    return 2;
var nonce=args[0];
var builder=WebApplication.CreateSlimBuilder();
builder.WebHost.UseUrls("http://127.0.0.1:19797");
var app=builder.Build();
app.MapGet("/health",()=>Results.Text("homecinema-online-probe:"+nonce));
using var shutdown=new CancellationTokenSource(TimeSpan.FromSeconds(90));
await app.RunAsync(shutdown.Token);
return 0;
