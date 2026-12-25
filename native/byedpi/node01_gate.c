#include "node01_gate.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <signal.h>
#include <sys/prctl.h>
#include <arpa/inet.h>
#include <ctype.h>
char node01_password[65];
char node01_host[254];
char node01_username[40];
int node01_profile;
unsigned short node01_test_port;
int node01_equal(const unsigned char *a,const char *b,size_t n) {
    unsigned int diff=0;
    for(size_t i=0;i<n;i++) diff|=a[i]^(unsigned char)b[i];
    return diff==0;
}
int node01_boot(int argc,char **argv) {
#ifdef NODE01_TEST
    if(argc!=3)return -1;
    char *end=0; long p=strtol(argv[2],&end,10);
    if(!end||*end||p<1||p>65535)return -1;
    node01_test_port=(unsigned short)p;
#else
    if(argc!=2)return -1;
#endif
    if(strlen(argv[1])!=1||argv[1][0]<'0'||argv[1][0]>'4')return -1;
    node01_profile=argv[1][0]-'0';
    pid_t parent=getppid();
    if(parent<=1||prctl(PR_SET_PDEATHSIG,SIGKILL)!=0||getppid()!=parent)return -1;
    /* Exec may inherit a signal mask from Android/Java. Enforce the hard
     * lifetime independently of UI timers and never let ALRM stay blocked. */
    sigset_t signal_set;
    if(signal(SIGALRM,SIG_DFL)==SIG_ERR||sigemptyset(&signal_set)||sigaddset(&signal_set,SIGALRM)||
       sigprocmask(SIG_UNBLOCK,&signal_set,NULL))return -1;
#ifdef NODE01_TEST
    alarm(3);
#else
    alarm(600);
#endif
    unsigned char line[65];
    size_t used=0;
    while(used<sizeof(line)){
        ssize_t n=read(STDIN_FILENO,line+used,sizeof(line)-used);
        if(n<=0)return -1;
        used+=(size_t)n;
    }
    if(line[64]!='\n')return -1;
    for(size_t i=0;i<64;i++) {
        unsigned char c=line[i];
        if(!((c>='0'&&c<='9')||(c>='a'&&c<='f')))return -1;
        node01_password[i]=(char)c;
    }
    memset(line,0,sizeof(line));
    node01_password[64]=0;
    /* Optional approved single DNS hostname, private stdin only. */
    size_t n=0, label=0;int dots=0,letters=0;
    for(;;){unsigned char ch; if(read(STDIN_FILENO,&ch,1)!=1)return -1;
        if(ch=='\n')break;
        if(n>=253)return -1;
        if(ch=='.'){
            if(label==0||node01_host[n-1]=='-')return -1;
            dots++;label=0;
        } else {
            if(!((ch>='a'&&ch<='z')||(ch>='0'&&ch<='9')||ch=='-')||(label==0&&ch=='-')||++label>63)return -1;
        }
        if(ch>='a'&&ch<='z')letters++;
        node01_host[n++]=(char)ch;
    }
    if(n&&(!dots||!label||!letters||node01_host[n-1]=='-'))return -1;
    node01_host[n]=0;
    unsigned char user[40];size_t u=0;
    while(u<40){ssize_t k=read(STDIN_FILENO,user+u,40-u);if(k<=0)return -1;u+=(size_t)k;}
    if(memcmp(user,"node01-",7)||user[39]!='\n')return -1;
    for(size_t i=7;i<39;i++)if(!((user[i]>='0'&&user[i]<='9')||(user[i]>='a'&&user[i]<='f')))return -1;
    memcpy(node01_username,user,39);node01_username[39]=0;memset(user,0,sizeof(user));
    if(!freopen("/dev/null","w",stderr))return -1;
    unsetenv("SS_LOCAL_PORT");unsetenv("SS_PLUGIN_OPTIONS");
    return 0;
}
int node01_target(const void *raw,size_t n,unsigned int ip,unsigned short port) {
#ifdef NODE01_TEST
    return n==9&&!memcmp(raw,"localhost",9)&&ntohl(ip)==0x7f000001&&ntohs(port)==node01_test_port;
#else
    /* Fixed neutral control only. No arbitrary hosts, private or reserved IPs. */
    static const char host[]="dl-cdn.alpinelinux.org";
    if(ntohs(port)!=443||!((n==sizeof(host)-1&&!memcmp(raw,host,n))||(node01_host[0]&&((n==strlen(node01_host)&&!memcmp(raw,node01_host,n))||(n==20&&!memcmp(raw,"prowlarr.servarr.com",20))))))return 0;
    uint32_t a=ntohl(ip);unsigned int x=a>>24,y=(a>>16)&255,z=(a>>8)&255;
    if(x==0||x==10||x==127||x>=224||(x==169&&y==254)||
       (x==172&&y>=16&&y<=31)||(x==192&&(y==168||y==0||y==88))||
       (x==100&&y>=64&&y<=127)||(x==198&&(y==18||y==19||(y==51&&z==100)))||
       (x==203&&y==0&&z==113))return 0;
    return 1;
#endif
}
