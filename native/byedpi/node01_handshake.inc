/* This is an included implementation; the only reachable request parser.
 * Incremental exact-size frames, no overread, credentials never logged. */
#include "node01_gate.h"
static int hc_send(int fd,const unsigned char *v,size_t n){
    return send(fd,(const char*)v,n,0)==(ssize_t)n?0:-1;
}
static void hc_next(struct eval *v,unsigned char s,unsigned short need) {
    memset(v->hc_frame,0,sizeof(v->hc_frame));
    v->hc_used=0;v->hc_need=need;v->hc_stage=s;
}
static int node01_handshake(struct poolhd *pool,struct eval *v,int et){
    if(et==POLLTIMEOUT)return -1;
    if(!v->hc_need)hc_next(v,0,2);
    unsigned char *b=v->hc_frame;
    while(v->hc_used<v->hc_need){
        ssize_t n=recv(v->fd,(char*)b+v->hc_used,v->hc_need-v->hc_used,0);
        if(n<0&&(errno==EAGAIN||errno==EWOULDBLOCK||errno==EINTR))return 0;
        if(n<=0)return -1;
        v->hc_used+=(unsigned short)n;
    }
    switch(v->hc_stage) {
    case 0:
        if(b[0]!=5||b[1]==0)return -1;
        v->hc_need=2+b[1];v->hc_stage=1;return 0;
    case 1: {
        int found=0;for(unsigned int i=2;i<v->hc_need;i++)if(b[i]==2)found=1;
        unsigned char r[]={5,found?2:255};
        if(hc_send(v->fd,r,2)||!found)return -1;
        hc_next(v,2,2);return 0;
    }
    case 2:
        if(b[0]!=1||b[1]!=39)return -1;
        v->hc_need=42;v->hc_stage=3;return 0;
    case 3:
        if(!node01_equal(b+2,node01_username,39)||b[41]!=64)return -1;
        v->hc_need=106;v->hc_stage=4;return 0;
    case 4: {
        int ok=node01_equal(b+42,node01_password,64);
        unsigned char r[]={1,ok?0:1};
        if(hc_send(v->fd,r,2)||!ok)return -1;
        hc_next(v,5,5);return 0;
    }
    case 5:
        /* HTTPS CONNECT, domain form only; no IP literals or UDP. */
        if(b[0]!=5||b[1]!=1||b[2]!=0||b[3]!=3||!b[4])return -1;
        v->hc_need=7+b[4];v->hc_stage=6;return 0;
    case 6: {
        union sockaddr_u dst={0};
        /* Exact allowed host/port before resolving any user-supplied name. */
#ifdef NODE01_TEST
        const char *host="localhost";unsigned short port=node01_test_port;
#else
        const char *host="dl-cdn.alpinelinux.org";unsigned short port=443;
#endif
        unsigned char l=b[4];
        int approved=strlen(host)==l&&!memcmp(b+5,host,l);
#ifndef NODE01_TEST
        approved=approved||(node01_host[0]&&((strlen(node01_host)==l&&!memcmp(b+5,node01_host,l))||(l==20&&!memcmp(b+5,"prowlarr.servarr.com",20))));
#endif
        if(!approved||((unsigned)b[5+l]<<8|b[6+l])!=port){
            resp_s5_error(v->fd,S_ER_GEN);return -1;
        }
        if(s5_get_addr((char*)b,v->hc_need,&dst,SOCK_STREAM)<0||dst.sa.sa_family!=AF_INET||
           !node01_target(b+5,l,dst.in.sin_addr.s_addr,dst.in.sin_port)){
            resp_s5_error(v->fd,S_ER_HOST);return -1;
        }
        hc_next(v,7,0);
        remove_timer(pool,v);
        v->flag=FLAG_S5;
        return connect_hook(pool,v,&dst,&on_connect);
    }
    default:return -1;
    }
}
