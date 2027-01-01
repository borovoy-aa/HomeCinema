SELECT name,severity,source,value FROM stats WHERE value>0 AND (severity='error' OR severity='data_loss') ORDER BY name;
