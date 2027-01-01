SELECT s.ts,s.dur,s.depth,tt.id AS track,p.pid,p.name AS process,t.tid,t.name AS thread,s.name AS slice
FROM slice s JOIN thread_track tt ON tt.id=s.track_id JOIN thread t USING(utid) LEFT JOIN process p USING(upid)
WHERE s.dur>=0 AND (p.pid=__PID__ OR p.name LIKE '%surfaceflinger%' OR p.name LIKE '%codec%' OR p.name LIKE '%media%')
ORDER BY s.ts;
