SELECT st.ts,st.dur,st.state,st.io_wait,st.blocked_function,t.tid,t.name AS thread
FROM thread_state st JOIN thread t USING(utid) JOIN process p USING(upid)
WHERE p.name='dev.hck.tv' AND st.dur>0 ORDER BY st.ts;
