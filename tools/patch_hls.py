"""Narrow compatibility patch for the pinned Lampa and hls.js bundle."""


def patch_hls(js):
    def replace(old, new, count=1):
        nonlocal js
        if js.count(old) != count:
            raise ValueError("Pinned Lampa HLS patch mismatch: " + old[:80])
        js = js.replace(old, new)

    replace("  function createProgram(src, videoEl, playdata, callbacks) {\n    var timeout = playdata.hls_manifest_timeout || 10000;", """  // Hls.js uses a separate manifest load policy; don't alter fragment XHR.
  function node01ManifestPolicy(playdata) {
    var requested = Number(playdata.hls_manifest_timeout);
    var timeout = isFinite(requested) && requested > 0 ? Math.max(1000, Math.min(60000, Math.round(requested))) : 20000;
    return {default: {maxTimeToFirstByteMs: timeout, maxLoadTimeMs: timeout,
      timeoutRetry: {maxNumRetry: 1, retryDelayMs: 500, maxRetryDelayMs: 1000},
      errorRetry: {maxNumRetry: 1, retryDelayMs: 1000, maxRetryDelayMs: 3000}}};
  }
  function createProgram(src, videoEl, playdata, callbacks) {""")
    replace("  function createParser(src, playdata, callbacks) {\n    var timeout = playdata.hls_manifest_timeout || 10000;", "  function createParser(src, playdata, callbacks) {")
    obsolete = """      manifestLoadTimeout: timeout,
      manifestLoadMaxRetryTimeout: playdata.hls_retry_timeout || 30000,"""
    replace(obsolete, "      manifestLoadPolicy: node01ManifestPolicy(playdata),", 2)
    replace("""      xhrSetup: function xhrSetup(xhr) {
        xhr.timeout = timeout;

        xhr.ontimeout = function () {
          console.log('Player', 'hls manifestLoadTimeout');
        };
      }
""", "", 2)
    # Avoid terminal comma for old TV engines.
    replace("      renderTextTracksNatively: false,\n    });", "      renderTextTracksNatively: false\n    });")
    replace("      manifestLoadPolicy: node01ManifestPolicy(playdata),\n    });", "      manifestLoadPolicy: node01ManifestPolicy(playdata)\n    });")
    replace("    _hls.loadSource(src);", "    if (typeof window.hcHlsObserve === 'function') window.hcHlsObserve(_hls, src, false);\n    _hls.loadSource(src);")
    replace("    _hls_parser.loadSource(src);", "    if (typeof window.hcHlsObserve === 'function') window.hcHlsObserve(_hls_parser, src, true);\n    _hls_parser.loadSource(src);")
    replace("console.log('Player', 'hls error', data.reason, data.details, data.fatal);", "console.log('Player', 'hls error', data.details, !!data.fatal);")
    replace("console.log('Player', 'hls parse error', data.reason, data.details, data.fatal);", "console.log('Player', 'hls parse error', data.details, !!data.fatal);")
    replace('if (data.reason === "no EXTM3U delimiter") {', 'if (data.reason === "no EXTM3U delimiter" && (!window.hcMediaFormat || window.hcMediaFormat(src) !== "hls")) {')
    replace("callbacks.error('details [' + data.details + '] fatal [' + data.fatal + ']', data.fatal);", "callbacks.error(window.hcHlsErrorMessage ? window.hcHlsErrorMessage(data) : 'HLS playback error', data.fatal);", 2)
    replace("    if (/\\.mpd/.test(src) && typeof dashjs !== 'undefined') {", "    var node01Format = window.hcMediaFormat ? window.hcMediaFormat(src) : '';\n    if ((node01Format === 'dash' || (!node01Format && /\\.mpd/i.test(src))) && typeof dashjs !== 'undefined') {")
    replace("    } else if (/\\.m3u8/.test(src)) {", "    } else if (node01Format === 'hls' || (!node01Format && /\\.m3u8/i.test(src))) {")
    return js
