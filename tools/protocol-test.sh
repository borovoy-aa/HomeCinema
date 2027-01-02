#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
d=build/java-test
mkdir -p "$d"
jar() {
    python3 tools/fetch_pinned.py "https://repo.maven.apache.org/maven2/$2" "$3" "$d/$1.jar"
}
jar json org/json/json/20250517/json-20250517.jar 3ea61b2a06e31edf1c91134fe9106b0ebb16628be169f3db75bc7a2b06b45796
jar nano org/nanohttpd/nanohttpd/2.3.1/nanohttpd-2.3.1.jar de864c47818157141a24c9acb36df0c47d7bf15b7ff48c90610f3eb4e5df0e58
j=build/intermediates/javac/release/compileReleaseJavaWithJavac/classes
sdk="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-35/android.jar}"
cp="$d:android/app/$j:tv/$j:$d/json.jar:$d/nano.jar:android/binaries/bcprov-jdk15to18-1.81.jar:$sdk"
javac -d "$d" -cp "$cp" test/Protocol.java test/SearchMoreWindowTest.java test/SourceSetupTest.java test/SavedSourceAlternateTest.java test/OnlineRelayTest.java test/UpdateReleaseTest.java test/ProfileHistoryTest.java test/ProfileProjectionTest.java test/ProfileBackupTest.java test/Audit39RegressionTest.java test/Audit525.java test/Projection525.java test/Expiry525.java test/Admission525Test.java test/Extra40.java test/Retained40.java test/Review40EdgeTest.java test/Review40ScopedAdmissionTest.java test/SearchResultsTest.java test/SearchAccountingTest.java test/SearchComparisonTest.java test/SearchGateTest.java test/SearchIsolationTest.java test/BoundedHttpRunnerTest.java test/PanelSessionsTest.java test/PanelCertificatesTest.java test/PanelHttpTest.java test/PanelRemoteTest.java test/RemoteRouteNetworkTest.java test/PanelHistoryTest.java test/GithubReportTest.java test/TvAppInfoTest.java test/TvToolkitPresenceTest.java test/PanelTvOverviewTest.java test/LanWatchdogTest.java test/P2pMeasureTest.java test/RuntimeReadinessTest.java test/PlaybackEvidenceTest.java test/ContentPlaybackEvidenceTest.java test/ScopedProxyRouteTest.java test/ProwlarrFailureEvidenceTest.java test/ScopedRouteSlotsTest.java test/ScopedEnginePoolTest.java test/ScopedMultiRouteTest.java test/RouteMemoryTest.java test/EmbeddedByeDpiTest.java test/ScopedRelayTest.java test/ScopedChildPoolTest.java test/SourceRouteChoiceTest.java test/PanelCastTest.java test/PanelCastBrowserFixture.java test/RootPreflightTest.java test/TvFileInboxTest.java test/TvFileProtocolTest.java test/TvHubNavigationTest.java test/PlaybackProtocolTest.java test/TorrentLocalApiTest.java test/OnlineCandidatesTest.java test/OnlineOwnerSearchTest.java test/OnlineDescriptorTest.java
# Broad review of build 40: the four genuine host contracts and browser-state JS.
# The same directory later receives the Flutter and real-browser observations.
mkdir -p build/broad40
javac -d "$d" -cp "$cp" test/broad40/*.java
for pass in 1 2 3; do
    for pair in network:NetworkMatrix repeat:RepeatHub tv:TvProjection media:MediaMatrix; do
        java -ea -cp "$cp" "dev.hck.homecinema.${pair#*:}" > "build/broad40/${pair%:*}$pass"
    done
    java -ea -cp "$cp" dev.hck.homecinema.ConcurrentScope
    node test/broad40_merge_test.js
    node test/broad40/tv_more.js > "build/broad40/js$pass"
done
java -ea -cp "$cp" dev.hck.homecinema.Protocol
java -ea -cp "$cp" dev.hck.homecinema.PlaybackProtocolTest
java -ea -cp "$cp" dev.hck.homecinema.TorrentLocalApiTest
java -ea -cp "$cp" dev.hck.homecinema.OnlineCandidatesTest
java -ea -cp "$cp" dev.hck.homecinema.OnlineOwnerSearchTest
java -ea -cp "$cp" dev.hck.homecinema.OnlineDescriptorTest
java -ea -cp "$cp" dev.hck.tv.SearchMoreWindowTest
java -ea -cp "$cp" dev.hck.tv.TvHubNavigationTest
python3 test/tv_hub_contract.py
java -ea -cp "$cp" dev.hck.homecinema.SourceSetupTest
java -ea -cp "$cp" dev.hck.homecinema.SavedSourceAlternateTest
java -ea -cp "$cp" dev.hck.homecinema.OnlineRelayTest
java -ea -cp "$cp" dev.hck.homecinema.UpdateReleaseTest
java -ea -cp "$cp" dev.hck.homecinema.ProfileHistoryTest
java -ea -cp "$cp" dev.hck.homecinema.ProfileProjectionTest
java -ea -cp "$cp" dev.hck.homecinema.ProfileBackupTest
java -ea -cp "$cp" dev.hck.homecinema.Audit39RegressionTest
# Independent post-c208879 audit: run BOTH public entry points with the supplied
# fixtures in fresh JVMs. Matching output alone is NOT an acceptance assertion.
for pass in 1 2 3; do
    for suite in Extra40 Retained40; do
        java -ea -cp "$cp" "dev.hck.homecinema.$suite" > "$d/review40-$suite-$pass.txt"
        python3 test/review40_gate.py "$suite" "$d/review40-$suite-$pass.txt"
        cmp "$d/review40-$suite-1.txt" "$d/review40-$suite-$pass.txt"
    done
    java -ea -cp "$cp" dev.hck.homecinema.Review40EdgeTest
    java -ea -cp "$cp" dev.hck.homecinema.Review40ScopedAdmissionTest
done
# Original independent probes + behavioral gate (not merely stable text).
: > "$d/audit525.txt"; : > "$d/projection525.txt"
for pass in 1 2 3; do
    java -ea -cp "$cp" dev.hck.homecinema.Audit525 >> "$d/audit525.txt"
    java -ea -cp "$cp" dev.hck.homecinema.Projection525 >> "$d/projection525.txt"
    java -ea -cp "$cp" dev.hck.homecinema.Expiry525 > "$d/expiry525-$pass.txt"
    grep -Fx 'after 11s: pending=0 continuation=false server wait above 100s=true' "$d/expiry525-$pass.txt"
    java -ea -cp "$cp" dev.hck.homecinema.Admission525Test
done
python3 test/gate525.py "$d/audit525.txt" "$d/projection525.txt"
java -ea -cp "$cp" dev.hck.homecinema.SearchResultsTest
java -ea -cp "$cp" dev.hck.homecinema.SearchAccountingTest
java -ea -cp "$cp" dev.hck.homecinema.SearchComparisonTest
java -ea -cp "$cp" dev.hck.homecinema.SearchGateTest
java -ea -cp "$cp" dev.hck.homecinema.SearchIsolationTest
java -ea -cp "$cp" dev.hck.homecinema.BoundedHttpRunnerTest
java -ea -cp "$cp" dev.hck.homecinema.PanelSessionsTest
java -ea -cp "$cp" dev.hck.homecinema.PanelCertificatesTest
java -ea -cp "$cp" dev.hck.homecinema.PanelHttpTest
java -ea -cp "$cp" dev.hck.homecinema.PanelRemoteTest
java -ea -cp "$cp" dev.hck.homecinema.RemoteRouteNetworkTest
java -ea -cp "$cp" dev.hck.homecinema.PanelHistoryTest
java -ea -cp "$cp" dev.hck.homecinema.GithubReportTest
java -ea -cp "$cp" dev.hck.homecinema.TvAppInfoTest
java -ea -cp "$cp" dev.hck.homecinema.TvToolkitPresenceTest
java -ea -cp "$cp" dev.hck.homecinema.PanelTvOverviewTest
java -ea -cp "$cp" dev.hck.homecinema.LanWatchdogTest
java -ea -cp "$cp" dev.hck.homecinema.P2pMeasureTest
java -ea -cp "$cp" dev.hck.homecinema.RuntimeReadinessTest
java -ea -cp "$cp" dev.hck.homecinema.PlaybackEvidenceTest
java -ea -cp "$cp" dev.hck.homecinema.ContentPlaybackEvidenceTest
java -ea -cp "$cp" dev.hck.homecinema.ScopedProxyRouteTest
java -ea -cp "$cp" dev.hck.homecinema.ProwlarrFailureEvidenceTest
java -ea -cp "$cp" dev.hck.homecinema.ScopedRouteSlotsTest
java -ea -cp "$cp" dev.hck.homecinema.ScopedEnginePoolTest
java -ea -cp "$cp" dev.hck.homecinema.ScopedMultiRouteTest
java -ea -cp "$cp" dev.hck.homecinema.RouteMemoryTest
cc -Wall -Wextra -Werror test/process_owner_probe.c -o "$d/process-owner-probe"
java -ea -cp "$cp" dev.hck.homecinema.EmbeddedByeDpiTest "$d/process-owner-probe"
java -ea -cp "$cp" dev.hck.homecinema.ScopedRelayTest
java -ea -cp "$cp" dev.hck.homecinema.ScopedChildPoolTest
java -ea -cp "$cp" dev.hck.homecinema.SourceRouteChoiceTest
java -ea -cp "$cp" dev.hck.homecinema.PanelCastTest
java -ea -cp "$cp" dev.hck.homecinema.RootPreflightTest
java -ea -cp "$cp" dev.hck.tv.TvFileInboxTest
java -ea -cp "$cp" dev.hck.homecinema.TvFileProtocolTest
# PR03: compile pure-JVM SAF/copy fixtures against the production classes.
javac -d "$d" -cp "$cp" test/Pr03SafCopySourceTest.java test/Pr03CopyCancelScopeTest.java test/Pr03FileStatusSnapshotTest.java test/TvFileInboxBoundariesTest.java test/TvFileWireBoundariesTest.java
for pass in 1 2 3; do
    java -ea -cp "$cp" dev.hck.homecinema.Pr03SafCopySourceTest
    java -ea -cp "$cp" dev.hck.homecinema.Pr03CopyCancelScopeTest
    java -ea -cp "$cp" dev.hck.homecinema.Pr03FileStatusSnapshotTest
    java -ea -cp "$cp" dev.hck.tv.TvFileInboxBoundariesTest
    # Existing lab fixture uses an isolated loopback-only TLS endpoint.
    sudo unshare --net bash -euc '
        ip link set lo up
        test -z "$(ip -4 route show default)"
        test -z "$(ip -6 route show default)"
        exec sudo -u "$1" "$2" -ea -cp "$3" dev.hck.homecinema.TvFileWireBoundariesTest
    ' -- "$USER" "$JAVA_HOME/bin/java" "$cp"
done
python3 test/pr03_tv_copy_prompts.py
for pass in 1 2 3; do python3 test/ux_tv_states.py; done
python3 tools/zapret2-lease-model-test.py
node test/starter_pack_test.js
node test/search_more_client_test.js
node test/addon_status_test.js
node test/hls_policy_test.js
node test/local_playback_client_test.js
node test/content_playback_client_test.js
node test/after_update_bridge_test.js
node test/panel_lan_client_test.js


node test/panel_drop_client_test.js

# Review36 regression matrix: run critical independent fixtures twice more
# after the full protocol pass. Each JVM/Node process starts clean; any
# failure remains gating. All endpoints are the test-owned fixtures.
for round in 2 3; do
    echo "NODE01 targeted network/media regression round $round"
    for suite in Audit39RegressionTest SearchIsolationTest SourceSetupTest ScopedProxyRouteTest ScopedMultiRouteTest ProwlarrFailureEvidenceTest ScopedChildPoolTest P2pMeasureTest OnlineDescriptorTest PlaybackEvidenceTest ContentPlaybackEvidenceTest; do
        java -ea -cp "$cp" "dev.hck.homecinema.$suite"
    done
    node test/hls_policy_test.js
    node test/content_playback_client_test.js
done
