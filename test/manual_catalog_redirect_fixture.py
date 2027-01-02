"""Pinned Prowlarr only, two loopback origins, synthetic strings and no peers."""
import os,sys,pathlib,tempfile,subprocess,threading,http.server,time,json,urllib.parse as u,urllib.request as w,urllib.error as e
from html import escape
from email.utils import formatdate
assert not open('/proc/net/route').read().splitlines()[1:] and not any(l.split()[-1]!='lo' for l in open('/proc/net/ipv6_route'))
work=pathlib.Path(sys.argv[1]); exe=work/'Prowlarr/Prowlarr'; mode=['direct']; observations=[]
marker='SYNTHETIC_TITLE_7Q'; catalog_marker='SYNTHETIC_KEY_7Q'; local_marker='SYNTHETIC_LOCAL_API_ONLY'
magnet='magnet:?xt=urn:btih:'+'1'*40
rss=('<rss version="2.0" xmlns:torznab="http://torznab.com/schemas/2015/feed"><channel><title>Local lab</title><link>http://127.0.0.1</link><description>Generated only</description><item><title>Lab synthetic</title><guid isPermaLink="false">123</guid><link>'+magnet+'</link><pubDate>'+formatdate(time.time()-60,usegmt=True)+'</pubDate><enclosure url="'+magnet+'" length="100" type="application/x-bittorrent"/><torznab:attr name="category" value="2000"/><torznab:attr name="seeders" value="0"/></item></channel></rss>').encode()
caps=b'<caps><server title="fixture"/><limits max="100" default="50"/><searching><search available="yes" supportedParams="q"/><tv-search available="yes" supportedParams="q"/><movie-search available="yes" supportedParams="q"/></searching><categories><category id="2000" name="Movies"/></categories></caps>'
class Trap(http.server.BaseHTTPRequestHandler):
 def log_message(self,*a):pass
 def do_GET(self):
  raw=self.path+'\n'+str(self.headers)
  observations.append((mode[0],marker in raw,catalog_marker in raw,local_marker in raw))
  self.send_response(200);self.send_header('Content-Type','application/rss+xml');self.send_header('Content-Length',str(len(rss)));self.end_headers();self.wfile.write(rss)
trap=http.server.ThreadingHTTPServer(('127.0.0.1',0),Trap);threading.Thread(target=trap.serve_forever,daemon=True).start()
class Origin(http.server.BaseHTTPRequestHandler):
 def log_message(self,*a):pass
 def do_GET(self):
  p=u.urlsplit(self.path);q=dict(u.parse_qsl(p.query))
  if q.get('apikey')!=catalog_marker:self.send_error(401);return
  if q.get('t')=='caps': data=caps;ct='application/xml'
  elif mode[0] in ('bare302','forward307'):
   assert marker in q.get('q',''), 'unexpected test query'
   loc='http://127.0.0.1:'+str(trap.server_port)+'/trap'
   if mode[0]=='forward307':loc+='?'+p.query
   self.send_response(302 if mode[0]=='bare302' else 307);self.send_header('Location',loc);self.send_header('Content-Length','0');self.end_headers();return
  else:data=rss;ct='application/rss+xml'
  self.send_response(200);self.send_header('Content-Type',ct);self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data)
origin=http.server.ThreadingHTTPServer(('127.0.0.1',0),Origin);threading.Thread(target=origin.serve_forever,daemon=True).start()
op=w.build_opener(w.ProxyHandler({}))
root=pathlib.Path(tempfile.mkdtemp(dir=work))
(root/'config.xml').write_text('<Config><BindAddress>127.0.0.1</BindAddress><Port>19996</Port><ApiKey>'+local_marker+'</ApiKey><AuthenticationMethod>External</AuthenticationMethod><AuthenticationRequired>DisabledForLocalAddresses</AuthenticationRequired><LaunchBrowser>False</LaunchBrowser><LogLevel>Error</LogLevel><UpdateMechanism>External</UpdateMechanism></Config>')
env={k:v for k,v in os.environ.items() if not any(p in k.lower() for p in ['proxy','token','key','pass'])};env.update(HOME=str(root),TMPDIR=str(root),DOTNET_CLI_HOME=str(root),XDG_DATA_HOME=str(root))
def api(path,method='GET',data=None):
 req=w.Request('http://127.0.0.1:19996/api/v1/'+path,data=None if data is None else json.dumps(data).encode(),headers={'X-Api-Key':local_marker,'Content-Type':'application/json'},method=method)
 try:
  with op.open(req,timeout=25) as x:return json.loads(x.read())
 except e.HTTPError as ex:raise RuntimeError('local API status '+str(ex.code))
with (root/'stdout').open('wb') as log:proc=subprocess.Popen([str(exe),'-nobrowser','-data='+str(root)],env=env,stdout=log,stderr=subprocess.STDOUT)
try:
 for _ in range(120):
  try:
   if api('system/status')['version']=='3.1.0.5799':break
  except Exception:time.sleep(.4)
 else:raise RuntimeError('Pinned runtime unavailable')
 item=next(i for i in api('indexer/schema') if i['implementation']=='Torznab' and i.get('name')=='Generic Torznab')
 item.update(name='Owned redirect gate',enable=True,appProfileId=api('appprofile')[0]['id'])
 for field in item['fields']:
  vals={'baseUrl':'http://127.0.0.1:'+str(origin.server_port),'apiPath':'/api','apiKey':catalog_marker}
  if field['name'] in vals:field['value']=vals[field['name']]
 idx=api('indexer','POST',item)['id'];print('Pinned Generic Torznab saved in sandbox',flush=True)
 for phase in ('bare302','forward307'):
  mode[0]=phase
  try:api('search?'+u.urlencode({'query':marker,'type':'search','indexerIds':idx}))
  except RuntimeError as err:print('Local API outcome',phase,str(err),flush=True)
  time.sleep(.2)
  matching=[x for x in observations if x[0]==phase]
  print(phase,'other-origin hits',len(matching),'title forwarded',any(x[1] for x in matching),'catalog-key forwarded',any(x[2] for x in matching),'local-Prowlarr-key forwarded',any(x[3] for x in matching),flush=True)
 assert not any(x[3] for x in observations),'local authentication leaked'
 # A source-directed redirect is a policy boundary even if this runtime refuses it.
 if any(x[0]=='forward307' and (x[1] or x[2]) for x in observations):print('EXTERNAL_SUPPORT=UNSUPPORTED; controlled cross-origin forwarding observed',flush=True)
 elif observations:print('EXTERNAL_SUPPORT=UNSUPPORTED; cross-origin request observed, no marker on detected request',flush=True)
 else:print('EXTERNAL_SUPPORT=UNSUPPORTED; no controlled redirect received, no safety conclusion',flush=True)
finally:proc.terminate();proc.wait(timeout=12);origin.shutdown();trap.shutdown()
