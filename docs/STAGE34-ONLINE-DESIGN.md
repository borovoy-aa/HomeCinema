# Stage 34 ordinary online: contract and integration gates

Pinned Lampac source revision: 98ea4bd3fab8f308feddd2769b732078d5978498 (same as tools/lampac-compat.sh). `Online/OnlineApi.cs` shows that `/lite/withsearch` is configuration, not actual title search. The existing enabled VkMovie and RutubeMovie controller routes accept explicit title, year, serial=0, rjson=true. RutubeMovie requires year; both filter long-form results. No new provider is enabled.

`Shared/Models/Templates/MovieTpl.cs` serializes {type:"movie",data:[MovieDto...]}; direct VK rows contain method=play and quality map, Rutube rows contain method=call with the local fixed play resolution route. `VideoTpl.cs` returns a second play descriptor after Rutube selection. These rows may contain headers, subtitles, ads and segment information. Do not silently drop those, invent a URL, skip ads or treat search as playback.

First candidate `OnlineCandidates`: exact schema projection, fixed local call route and numeric generation token, scope and TTL, explicit year, limited result count/size, no URL or credentials in UI. It is not exposed in production until an authenticated owner search and playback path have independent integration tests.

Integration plan:
1. Explicit on-phone title and year search on the selected TV, using only current owned Lampac session; per-provider ready/empty/unavailable evidence.
2. Offer a short-lived opaque result. Resolve Rutube's fixed local call on explicit selection; preserve data for the existing TV Lampa playback stack, not a new anonymous network relay. For incompatible descriptors fail with useful reason rather than discard headers, subtitles, VAST or other provider requirements.
3. Confirm selected TV and replacement; report immutable command/ACK and actual first frame using existing TV content evidence. Playback remains direct TV-to-source unless a separately authorized transport and measurement is supported. No generic server proxy or DNS changes.
4. Synthetic fake Lampac responses and actual loopback Lampa video tests first; live provider data and physical device tests are explicitly pending.

Local synthetic JVM projection checks pass. No live films were retrieved for testing.
