/* Actual patched netutils LAN policy, host sanitizer fixture. No sockets are opened. */
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include <arpa/inet.h>
#include <netinet/in.h>
#include "netutils.h"

static void peer4(struct sockaddr_in *s,const char *address,int port){
    memset(s,0,sizeof(*s));s->sin_family=AF_INET;s->sin_port=htons(port);
    assert(inet_pton(AF_INET,address,&s->sin_addr)==1);
}
static void peer6(struct sockaddr_in6 *s,const char *address,int p,unsigned int scope){
    memset(s,0,sizeof(*s));s->sin6_family=AF_INET6;s->sin6_port=htons(p);s->sin6_scope_id=scope;
    assert(inet_pton(AF_INET6,address,&s->sin6_addr)==1);
}
int main(void){
    unsigned char local[4]={192,168,1,10}, peer[4]={192,168,1,20}, outside[4]={192,168,2,20};
    unsigned char public4[4]={8,8,8,8}, network[4]={192,168,1,0}, broadcast[4]={192,168,1,255};
    unsigned char v6[16], peer6a[16], global6[16];
    assert(inet_pton(AF_INET6,"fe80::10",v6)==1);
    assert(inet_pton(AF_INET6,"fe80::20",peer6a)==1);
    assert(inet_pton(AF_INET6,"2001:db8::20",global6)==1);
    node01_lan_clear();
    assert(!node01_lan_control_peer(local,4,0,peer,4,0));
    unsigned short port=0;
    assert(netutils_init_socket(&port,0,0)==-1); // fail before socket creation
    assert(!node01_lan_configure(public4,24,NULL,0,3,1));
    assert(!node01_lan_configure(local,0,NULL,0,3,1));
    assert(!node01_lan_configure(network,24,NULL,0,3,1));
    assert(!node01_lan_configure(local,24,global6,64,3,1));
    assert(!node01_lan_configure(local,24,v6,64,0,1));
    assert(!node01_lan_configure(local,24,v6,64,3,0));
    assert(node01_lan_configure(local,24,v6,64,3,1));
    assert(!node01_lan_configure(local,24,v6,64,3,1)); // immutable receiver run
    assert(node01_lan_has6());
    assert(node01_lan_control_peer(local,4,0,peer,4,0));
    assert(!node01_lan_control_peer(local,4,0,outside,4,0));
    assert(!node01_lan_control_peer(local,4,0,public4,4,0));
    assert(!node01_lan_control_peer(local,4,0,network,4,0));
    assert(!node01_lan_control_peer(local,4,0,broadcast,4,0));
    assert(!node01_lan_control_peer(local,4,0,local,4,0));
    assert(!node01_lan_control_peer(outside,4,0,peer,4,0));
    assert(node01_lan_control_peer(v6,16,3,peer6a,16,3));
    assert(node01_lan_control_peer(v6,16,0,peer6a,16,3)); // Linux may omit local scope on getsockname
    assert(!node01_lan_control_peer(v6,16,2,peer6a,16,3));
    assert(!node01_lan_control_peer(v6,16,3,peer6a,16,2));
    assert(!node01_lan_control_peer(v6,16,3,global6,16,3));
    assert(!node01_lan_control_peer(local,4,0,peer6a,16,3));
    struct sockaddr_in e,a;peer4(&e,"192.168.1.20",1234);peer4(&a,"192.168.1.20",1234);
    assert(node01_lan_same_peer(&e,sizeof(e),&a,sizeof(a),1));
    peer4(&a,"192.168.1.20",1235);
    assert(node01_lan_same_peer(&e,sizeof(e),&a,sizeof(a),0));
    assert(!node01_lan_same_peer(&e,sizeof(e),&a,sizeof(a),1));
    peer4(&a,"192.168.1.21",1234);
    assert(!node01_lan_same_peer(&e,sizeof(e),&a,sizeof(a),0));
    assert(!node01_lan_same_peer(&e,1,&a,sizeof(a),0));
    struct sockaddr_in6 e6,a6;peer6(&e6,"fe80::20",1234,3);peer6(&a6,"fe80::20",1234,3);
    assert(node01_lan_same_peer(&e6,sizeof(e6),&a6,sizeof(a6),1));
    peer6(&a6,"fe80::20",1234,4);
    assert(!node01_lan_same_peer(&e6,sizeof(e6),&a6,sizeof(a6),0));
    node01_lan_clear();
    assert(!node01_lan_control_peer(local,4,0,peer,4,0));
    assert(!node01_lan_has6());
    assert(node01_lan_configure(local,24,NULL,0,3,1));
    assert(!node01_lan_has6());
    assert(!node01_lan_control_peer(v6,16,3,peer6a,16,3));
    node01_lan_clear();
    puts("LAN guard: unconfigured bind denied, exact subnet and destination, wrong peer/port/scope, IPv6 link-local, ambiguity/clear OK");
    return 0;
}
