"""Pinned ByeDPI build: only expected source files, explicit constrained gate."""
import pathlib, shutil, tarfile, sys
from fetch_pinned import download_pinned
PIN="97bdf6b4735ae0d004bed76aee4af0372cd55ab7"
SHA="7dae0cdeb2425ed51f66493446478d1c131c80e77c831f21a57f0c078ee7c1e4"
ROOT=pathlib.Path('build/byedpi-source')
FILES=('main.c','proxy.c','conev.c','extend.c','desync.c','mpool.c','packets.c','proxy.h','params.h','conev.h','extend.h','desync.h','mpool.h','packets.h','error.h','kavl.h','win_service.h','LICENSE')
def replace(path,before,after):
    s=path.read_text()
    if s.count(before)!=1: raise RuntimeError(f'patch anchor {path.name}')
    path.write_text(s.replace(before,after))
def prepare(archive):
    if ROOT.exists(): shutil.rmtree(ROOT)
    ROOT.mkdir(parents=True)
    with tarfile.open(archive,'r:gz') as t:
        for name in FILES:
            f=t.getmember('byedpi-'+PIN+'/'+name)
            if not f.isfile() or f.size>1000000: raise RuntimeError('invalid upstream file')
            (ROOT/name).write_bytes(t.extractfile(f).read())
    for name in ('node01_gate.c','node01_gate.h','node01_handshake.inc'):
        shutil.copyfile(pathlib.Path('native/byedpi')/name,ROOT/name)
    main=ROOT/'main.c'
    replace(main,'int main(int argc, char **argv) \n{','''#include "node01_gate.h"
int main(int argc, char **argv)
{
    if(node01_boot(argc,argv))return 1;
    char *plain[]={"node01-ciadpi","-i","socks5://127.0.0.1","-U","-X","-c","8","-x","0",NULL};
    char *split[]={"node01-ciadpi","-i","socks5://127.0.0.1","-U","-X","-c","8","-x","0","-K","t","-s","1",NULL};
    char *sni_tcp[]={"node01-ciadpi","-i","socks5://127.0.0.1","-U","-X","-c","8","-x","0","-K","t","-s","0+sm",NULL};
    char *sni_record[]={"node01-ciadpi","-i","socks5://127.0.0.1","-U","-X","-c","8","-x","0","-K","t","-r","0+sm",NULL};
    char *combined[]={"node01-ciadpi","-i","socks5://127.0.0.1","-U","-X","-c","8","-x","0","-K","t","-r","0+sm","-s","1",NULL};
    /* Exact immutable profiles; never pass user input to upstream getopt. */
    switch(node01_profile){
        case 0:argv=plain;argc=9;break;
        case 1:argv=split;argc=13;break;
        case 2:argv=sni_tcp;argc=13;break;
        case 3:argv=sni_record;argc=13;break;
        case 4:argv=combined;argc=15;break;
        default:return 1;
    }
''')
    replace(main,'    LOG(LOG_S, "listen address: %s:%d\\n",','''    /* Forced constraints even after our immutable upstream profile parse. */
    params.laddr.in.sin_port=htons(0);
    params.laddr.in.sin_addr.s_addr=htonl(INADDR_LOOPBACK);
    params.laddr.in.sin_family=AF_INET;
    params.mode=MODE_SOCKS5;params.udp=0;params.ipv6=0;
    LOG(LOG_S, "listen address: %s:%d\\n",''')
    conev=ROOT/'conev.h'
    replace(conev,'    int fd;    \n    int index;', '''    int fd;
    unsigned short hc_used,hc_need;
    unsigned char hc_stage,hc_frame[512];
    int index;''')
    proxy=ROOT/'proxy.c'
    replace(proxy,'        rval->addr = client;','''        rval->addr = client;
        set_timer(pool,rval,3500,TV_TIMEOUT);''')
    replace(proxy,'int on_request(struct poolhd *pool, struct eval *val, int et)\n{','''#include "node01_handshake.inc"
int on_request(struct poolhd *pool, struct eval *val, int et)
{
    return node01_handshake(pool,val,et);
}
#if 0
int upstream_unreachable_on_request(struct poolhd *pool, struct eval *val, int et)
{''')
    replace(proxy,'\n\nint on_connect(struct poolhd *pool, struct eval *val, int et)','\n#endif\n\nint on_connect(struct poolhd *pool, struct eval *val, int et)')
    replace(proxy,'    return start_event_loop(fd);','''    struct sockaddr_in actual={0};socklen_t len=sizeof(actual);
    if(getsockname(fd,(struct sockaddr*)&actual,&len)||actual.sin_family!=AF_INET||
       actual.sin_addr.s_addr!=htonl(INADDR_LOOPBACK)||!actual.sin_port){close(fd);return -1;}
    printf("READY %u\\n",(unsigned)ntohs(actual.sin_port));fflush(stdout);
    return start_event_loop(fd);''')
    # Silence upstream output that can mention hosts/addresses. READY stays explicit.
    error=ROOT/'error.h'
    replace(error,'static void LOG(int s, const char *str, ...) {','static void LOG(int s, const char *str, ...) {\n        return;')
    # Cache file export is not a NODE01 feature. Disable the unreachable
    # raw-address dump, including upstream pointer-before-array iterator warning.
    mpool=ROOT/'mpool.c'
    replace(mpool,'void dump_cache(struct mphdr *hdr, FILE *out, struct desync_params *dp)\n{','void dump_cache(struct mphdr *hdr, FILE *out, struct desync_params *dp) { return; }\n#if 0\nvoid upstream_unreachable_dump_cache(struct mphdr *hdr, FILE *out, struct desync_params *dp)\n{')
    replace(mpool,'\n\nvoid load_cache(struct mphdr *hdr, FILE *in, struct desync_params *dp)','\n#endif\n\nvoid load_cache(struct mphdr *hdr, FILE *in, struct desync_params *dp)')
    print('Pinned and constrained ByeDPI sources prepared')
if __name__=='__main__':
    a=pathlib.Path('build/byedpi-'+PIN+'.tar.gz')
    a.parent.mkdir(exist_ok=True)
    download_pinned('https://codeload.github.com/hufrea/byedpi/tar.gz/'+PIN,SHA,a)
    prepare(a)
