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
    # Hls.js emits a recoverable buffer stall even at the last frame on some
    # WebViews. Keep the observer's numeric journal intact; actual waiting/
    # playing events already control the loading indicator, while a fatal
    # buffer error and every other error still use the ordinary error path.
    replace("console.log('Player', 'hls error', data.details, !!data.fatal);",
            "console.log('Player', 'hls error', data.details, !!data.fatal);\n      if (data.fatal === false && data.details === 'bufferStalledError') return;")
    # A real ended event must also dismiss any outstanding loading indicator.
    replace("    _video.addEventListener('ended', function () {\n      listener$9.send('ended', {});",
            "    _video.addEventListener('ended', function () {\n      loader(false);\n      listener$9.send('ended', {});")
    replace('if (data.reason === "no EXTM3U delimiter") {', 'if (data.reason === "no EXTM3U delimiter" && (!window.hcMediaFormat || window.hcMediaFormat(src) !== "hls")) {')
    replace("callbacks.error('details [' + data.details + '] fatal [' + data.fatal + ']', data.fatal);", "callbacks.error(window.hcHlsErrorMessage ? window.hcHlsErrorMessage(data) : 'HLS playback error', data.fatal);", 2)
    replace("    if (/\\.mpd/.test(src) && typeof dashjs !== 'undefined') {", "    var node01Format = window.hcMediaFormat ? window.hcMediaFormat(src) : '';\n    if ((node01Format === 'dash' || (!node01Format && /\\.mpd/i.test(src))) && typeof dashjs !== 'undefined') {")
    replace("    } else if (/\\.m3u8/.test(src)) {", "    } else if (node01Format === 'hls' || (!node01Format && /\\.m3u8/i.test(src))) {")
    # Keep provider-declared format only when URL does not already signal a
    # specific container. Observe the actual route after preroll, not ad media.
    replace("    var node01Format = window.hcMediaFormat ? window.hcMediaFormat(src) : '';",
            "    var node01Data = Player.playdata() || {};\n    var node01Format = window.hcMediaFormat ? window.hcMediaFormat(src, node01Data.node01_media_format) : '';\n    function node01Route(engine) { if (window.hcPlaybackRoute) window.hcPlaybackRoute(engine, src, node01Format, node01Data, _video, !!node01PlaybackData); }")
    replace("      DashStream.create(src, _video, {", "      node01Format = 'dash'; node01Route(4);\n      DashStream.create(src, _video, {")
    replace("      if (navigator.userAgent.toLowerCase().indexOf('maple') > -1) src += '|COMPONENT=HLS';", "      node01Format = 'hls';\n      if (navigator.userAgent.toLowerCase().indexOf('maple') > -1) src += '|COMPONENT=HLS';")
    replace("        if (use_program) {\n          HlsStream.createProgram", "        if (use_program) {\n          node01Route(2);\n          HlsStream.createProgram")
    replace("        } else if (!change_quality && !PlayerIPTV.playning()) {\n          HlsStream.createParser", "        } else if (!change_quality && !PlayerIPTV.playning()) {\n          node01Route(3);\n          HlsStream.createParser")
    replace("        } else load$4(src);\n      } else load$4(src);\n    } else if (TsStream.supported()", "        } else { node01Route(1); load$4(src); }\n      } else { node01Route(1); load$4(src); }\n    } else if (TsStream.supported()")
    replace("      console.log('Player', 'use mpegts.js for:', src);", "      node01Route(5);")
    replace("      probeTs(src);\n    } else load$4(src);", "      node01Route(5); probeTs(src);\n    } else { node01Route(1); load$4(src); }")
    # Actual media element error path. Do not dump raw browser error messages.
    replace("      var msg = (error.message || '').toUpperCase();\n\n      if (msg.indexOf('EMPTY SRC') == -1) {",
            "      var msg = (error.message || '').toUpperCase();\n\n      if (msg.indexOf('EMPTY SRC') == -1) {\n        var node01Error = window.hcVideoError ? window.hcVideoError(error) : '';")
    replace("error: Lang.translate('player_error_one'),", "error: node01Error || Lang.translate('player_error_one'),", 1)
    replace("          if (tryTsFallback()) return;\n          listener$9.send('error', {\n            error: Lang.translate('player_error_two'),", "          if (tryTsFallback()) return;\n          listener$9.send('error', {\n            error: node01Error || Lang.translate('player_error_two'),")
    replace("error: 'code [' + error.code + '] details [' + msg + ']',", "error: node01Error || 'Video error',")
    # Avoid direct fallback after known HLS returned an invalid manifest.
    replace('window.hcMediaFormat(src) !== "hls"', 'window.hcMediaFormat(src, playdata.node01_media_format) !== "hls"')
    # Preroll can trigger Player.destroy() while it is active. The pinned
    # destroy$4 clears global work; the original ad completion then starts
    # content without restoring it. Bind the actual content data before
    # start listeners, and carry it explicitly to the media dispatcher.
    replace("  function url$2(src, change_quality) {", "  function url$2(src, change_quality, node01PlaybackData) {")
    replace("    var node01Data = Player.playdata() || {};", "    var node01Data = node01PlaybackData || Player.playdata() || {};")
    replace("HlsStream.shouldUseProgram(_video, Player.playdata())", "HlsStream.shouldUseProgram(_video, node01Data)")
    replace("HlsStream.createProgram(src, _video, Player.playdata(),", "HlsStream.createProgram(src, _video, node01Data,")
    replace("HlsStream.createParser(src, Player.playdata(),", "HlsStream.createParser(src, node01Data,")
    replace("      Preroll.show(data, function () {\n        listener$7.send('start', data);\n        console.log('Player', 'play url', data.url);\n        PlayerVideo.url(Torserver.toPlayUrl(data.url));",
            "      Preroll.show(data, function () {\n        work = data;\n        listener$7.send('start', data);\n        console.log('Player', 'play url', data.url);\n        PlayerVideo.url(Torserver.toPlayUrl(data.url), false, data);")
    return js
