SELECT ts,dur,surface_frame_token,display_frame_token,jank_type,on_time_finish,present_type,layer_name,p.pid,p.name AS process
FROM actual_frame_timeline_slice f LEFT JOIN process p USING(upid)
WHERE p.pid=__PID__ OR p.name='/system/bin/surfaceflinger' OR layer_name LIKE '%TvPlayback%' ORDER BY ts;
