-- Keep all named slices for relevant threads and the codec/compositor so causal joins can be audited.
SELECT s.ts,s.dur,p.name AS process,t.name AS thread,s.name AS slice
FROM slice s JOIN thread_track tt ON tt.id=s.track_id JOIN thread t USING(utid) LEFT JOIN process p USING(upid)
WHERE s.dur>=0 AND (p.name='dev.hck.tv' OR p.name LIKE '%surfaceflinger%' OR p.name LIKE '%codec%' OR p.name LIKE '%media%')
ORDER BY s.ts;
