#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
d=build/runtime-test
mkdir -p "$d"
python3 - "$d" <<'PY'
import tarfile,io,sys
from pathlib import Path
d=Path(sys.argv[1])
def add(t,name,data):
    b=data.encode();i=tarfile.TarInfo(name);i.mode=0o644;i.size=len(b);t.addfile(i,io.BytesIO(b))
with tarfile.open(d/'links.tar','w') as t:
    i=tarfile.TarInfo('link');i.type=tarfile.SYMTYPE;i.linkname='/real';t.addfile(i)
    add(t,'link/inside','guest')
    i=tarfile.TarInfo('escape');i.type=tarfile.SYMTYPE;i.linkname='../../../outside';t.addfile(i)
    add(t,'escape/kept-inside','guest')
with tarfile.open(d/'bad.tar','w') as t:add(t,'../outside','unsafe')
PY
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/GuestTar.java test/RuntimeTest.java
java -ea -cp "$d" dev.hck.homecinema.RuntimeTest android/binaries/assets/alpine-rootfs.bin "$d/links.tar" "$d/bad.tar"
sh -n android/app/src/main/assets/runtime/prowlarr-install.sh
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/RetryBudget.java android/app/src/main/java/dev/hck/homecinema/InstallResult.java test/RecoveryTest.java
java -ea -cp "$d" dev.hck.homecinema.RecoveryTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/OwnedTempCleanup.java test/OwnedTempCleanupTest.java
java -ea -cp "$d" dev.hck.homecinema.OwnedTempCleanupTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/AdbWire.java test/AdbWireTest.java
java -ea -cp "$d" dev.hck.homecinema.AdbWireTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/MetricsRate.java test/MetricsRateTest.java
java -ea -cp "$d" dev.hck.homecinema.MetricsRateTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/GuestTar.java android/app/src/main/java/dev/hck/homecinema/RuntimeZip.java test/RuntimeZipTest.java
java -ea -cp "$d" dev.hck.homecinema.RuntimeZipTest
javac -d "$d" shared/src/main/java/dev/hck/diag/Journal.java shared/src/main/java/dev/hck/diag/ActionTrace.java test/JournalTest.java test/ActionTraceTest.java
java -ea -cp "$d" dev.hck.diag.JournalTest
javac -cp "$d" -d "$d" android/app/src/main/java/dev/hck/homecinema/DotFailureCard.java test/DotFailureCardTest.java
java -ea -cp "$d" dev.hck.homecinema.DotFailureCardTest
java -ea -cp "$d" dev.hck.diag.ActionTraceTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/TraceSync.java test/TraceSyncTest.java
java -ea -cp "$d" dev.hck.homecinema.TraceSyncTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/RuntimeGate.java test/RuntimeGateTest.java
java -ea -cp "$d" dev.hck.homecinema.RuntimeGateTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/NetworkRecovery.java test/NetworkRecoveryTest.java
java -ea -cp "$d" dev.hck.homecinema.NetworkRecoveryTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/StatusMetrics.java test/StatusMetricsTest.java
java -ea -cp "$d" dev.hck.homecinema.StatusMetricsTest
javac -d "$d" shared/src/main/java/dev/hck/diag/ReadBudget.java test/ReadBudgetTest.java
java -ea -cp "$d" dev.hck.diag.ReadBudgetTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/ServiceWork.java test/ServiceWorkTest.java
java -ea -cp "$d" dev.hck.homecinema.ServiceWorkTest
javac -d "$d" tv/src/main/java/dev/hck/tv/PinnedTls.java tv/src/main/java/dev/hck/tv/LocalResourcePolicy.java test/TvClientTest.java
java -ea -cp "$d" dev.hck.tv.TvClientTest
javac -d "$d" shared/src/main/java/dev/hck/diag/LanProbe.java test/LanProbeTest.java
java -ea -cp "$d" dev.hck.diag.LanProbeTest

javac -d "$d" android/app/src/main/java/dev/hck/homecinema/TvClientVersion.java test/TvClientVersionTest.java
java -ea -cp "$d" dev.hck.homecinema.TvClientVersionTest

javac -d "$d" shared/src/main/java/dev/hck/diag/EnrollProbe.java shared/src/main/java/dev/hck/diag/LanProbe.java android/app/src/main/java/dev/hck/homecinema/RouteAssessment.java android/app/src/main/java/dev/hck/homecinema/Presence.java android/app/src/main/java/dev/hck/homecinema/PlaybackEvidence.java android/app/src/main/java/dev/hck/homecinema/ContentPlaybackEvidence.java shared/src/main/java/dev/hck/diag/ContentPlaybackReport.java shared/src/main/java/dev/hck/diag/DiagnosticMedia.java test/LinkDiagnosticsTest.java
java -ea -cp "$d" dev.hck.homecinema.LinkDiagnosticsTest

javac -d "$d" android/app/src/main/java/dev/hck/homecinema/GuestDnsPlan.java android/app/src/main/java/dev/hck/homecinema/NetworkCheck.java test/GuestDnsPlanTest.java
java -ea -cp "$d" dev.hck.homecinema.GuestDnsPlanTest

javac -d "$d" android/app/src/main/java/dev/hck/homecinema/NetworkCheck.java android/app/src/main/java/dev/hck/homecinema/LocalProxyProbe.java test/LocalProxyProbeTest.java
java -ea -cp "$d" dev.hck.homecinema.LocalProxyProbeTest
python3 test/local_proxy_smoke.py "$d"

javac -cp "$d" -d "$d" shared/src/main/java/dev/hck/diag/ReadBudget.java android/app/src/main/java/dev/hck/homecinema/DohProbe.java test/DohProbeTest.java
java -ea -cp "$d" dev.hck.homecinema.DohProbeTest

javac -d "$d" android/app/src/main/java/dev/hck/homecinema/NetworkChangeSignal.java test/NetworkChangeSignalTest.java
java -ea -cp "$d" dev.hck.homecinema.NetworkChangeSignalTest

javac -d "$d" android/app/src/main/java/dev/hck/homecinema/PanelRenewal.java test/PanelRenewalTest.java
java -ea -cp "$d" dev.hck.homecinema.PanelRenewalTest

javac -d "$d" android/app/src/main/java/dev/hck/homecinema/PersonalMediaIndex.java test/PersonalMediaIndexTest.java
java -ea -cp "$d" dev.hck.homecinema.PersonalMediaIndexTest

javac -d "$d" android/app/src/main/java/dev/hck/homecinema/MediaDoctor.java test/MediaDoctorTest.java
java -ea -cp "$d" dev.hck.homecinema.MediaDoctorTest

javac -d "$d" android/app/src/main/java/dev/hck/homecinema/TvFitAdvisor.java test/TvFitAdvisorTest.java
java -ea -cp "$d" dev.hck.homecinema.TvFitAdvisorTest

# NODE Drop: private single-file gate (real HTTPS path covered by protocol suite).
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/NodeDrop.java test/NodeDropTest.java
java -ea -cp "$d" dev.hck.homecinema.NodeDropTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/NodeDrop.java android/app/src/main/java/dev/hck/homecinema/DropQueuePlan.java android/app/src/main/java/dev/hck/homecinema/DropQueueWriter.java android/app/src/main/java/dev/hck/homecinema/DropQueueInbox.java test/DropQueuePlanTest.java test/DropQueueWriterTest.java test/DropQueueInboxTest.java
java -ea -cp "$d" dev.hck.homecinema.DropQueuePlanTest
java -ea -cp "$d" dev.hck.homecinema.DropQueueWriterTest
java -ea -cp "$d" dev.hck.homecinema.DropQueueInboxTest
node test/panel_queue_digest_test.js


# Explicit, unprivileged visibility hints for an existing external rooted module.
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/RootCompatibility.java test/RootCompatibilityTest.java
java -ea -cp "$d" dev.hck.homecinema.RootCompatibilityTest

# Foreground remote session / no replay / bounded lifetime and command allow-list
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/TvRemoteSession.java android/app/src/main/java/dev/hck/homecinema/RemoteInput.java test/TvRemoteSessionTest.java
java -ea -cp "$d" dev.hck.homecinema.TvRemoteSessionTest

# Native foreground notification: pure status projection, no Android runtime needed.
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/ServerNotice.java test/ServerNoticeTest.java
java -ea -cp "$d" dev.hck.homecinema.ServerNoticeTest

# Activity-only idle worker and external parser return gating
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/IdleSerialExecutor.java android/app/src/main/java/dev/hck/homecinema/ParserReturnGate.java test/IdleSerialExecutorTest.java
java -ea -cp "$d" dev.hck.homecinema.IdleSerialExecutorTest

# Stage 34 transport-independent bounded playback command and desired-state registry.
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/MediaRange.java android/app/src/main/java/dev/hck/homecinema/PlaybackContent.java android/app/src/main/java/dev/hck/homecinema/QualityAdvisor.java shared/src/main/java/dev/hck/diag/PlaybackTiming.java android/app/src/main/java/dev/hck/homecinema/PlaybackCommandStore.java test/PlaybackCommandStoreTest.java
java -ea -cp "$d" dev.hck.homecinema.PlaybackCommandStoreTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/MediaRange.java test/MediaRangeTest.java
java -ea -cp "$d" dev.hck.homecinema.MediaRangeTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/PlaybackStreams.java test/PlaybackStreamsTest.java
java -ea -cp "$d" dev.hck.homecinema.PlaybackStreamsTest
javac -d "$d" tv/src/main/java/dev/hck/tv/PlaybackReadCache.java test/PlaybackReadCacheTest.java
java -ea -cp "$d" dev.hck.tv.PlaybackReadCacheTest
javac -d "$d" android/app/src/main/java/dev/hck/homecinema/PlaybackHistory.java test/PlaybackHistoryTest.java
java -ea -cp "$d" dev.hck.homecinema.PlaybackHistoryTest

javac -d "$d" android/app/src/main/java/dev/hck/homecinema/QualityAdvisor.java test/QualityAdvisorTest.java
java -ea -cp "$d" dev.hck.homecinema.QualityAdvisorTest
javac -d "$d" shared/src/main/java/dev/hck/diag/RangeRateMeter.java test/RangeRateMeterTest.java
java -ea -cp "$d" dev.hck.diag.RangeRateMeterTest
javac -d "$d" shared/src/main/java/dev/hck/diag/PlaybackTiming.java test/PlaybackTimingTest.java
java -ea -cp "$d" dev.hck.diag.PlaybackTimingTest

# Repeat the DNS policy, network lifecycle and exported diagnostic projection
# on fresh JVMs; no actual external DNS queries or automatic configuration.
for round in 2 3; do
    echo "NODE01 targeted local regression round $round"
    for suite in GuestDnsPlanTest NetworkRecoveryTest DotFailureCardTest; do
        java -ea -cp "$d" "dev.hck.homecinema.$suite"
    done
done
