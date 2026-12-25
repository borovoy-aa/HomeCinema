/* Host fixture: actual patched nfq_init copied from pinned upstream by test script.
 * No real netlink calls. All handles and counters are simulated. */
#include <assert.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdio.h>
#define __ANDROID__ 1
#define DLOG_CONDUP(...) ((void)0)
#define DLOG_PERROR(...) ((void)0)
#define DLOG_ERR(...) ((void)0)
#define DLOG(...) ((void)0)
#define NFQA_CFG_F_FAIL_OPEN 1
#define NFQNL_COPY_PACKET 2
#define Q_MAXLEN 64
#define Q_RCVBUF 1024
struct nfq_handle{int v;};
struct nfq_q_handle{int v;};
struct nfq_cb_data{int v;};
static struct nfq_handle h0;
static struct nfq_q_handle q0;
static struct {unsigned qnum;} params={12345};
static int conflict,flagsfail,destroy_count,close_count,pf_count,flag_count;
static void nfq_cb(void){}
static struct nfq_handle *nfq_open(void){return &h0;}
static void nfq_close(struct nfq_handle *h){assert(h==&h0);close_count++;}
static int nfq_unbind_pf(struct nfq_handle *h,int af){(void)h;(void)af;pf_count++;return -1;}
static int nfq_bind_pf(struct nfq_handle *h,int af){(void)h;(void)af;pf_count++;return -1;}
static struct nfq_q_handle *nfq_create_queue(struct nfq_handle *h,unsigned n,void (*cb)(void),void *d){
    assert(h==&h0&&n==params.qnum&&cb==nfq_cb&&d);return conflict?NULL:&q0;
}
static void nfq_destroy_queue(struct nfq_q_handle *q){assert(q==&q0);destroy_count++;}
static int nfq_set_mode(struct nfq_q_handle *q,int mode,int size){assert(q==&q0&&mode==NFQNL_COPY_PACKET&&size==0xffff);return 0;}
static int nfq_set_queue_maxlen(struct nfq_q_handle *q,int len){assert(q==&q0&&len==Q_MAXLEN);return 0;}
static int nfq_set_queue_flags(struct nfq_q_handle *q,int a,int b){assert(q==&q0&&a==NFQA_CFG_F_FAIL_OPEN&&b==NFQA_CFG_F_FAIL_OPEN);flag_count++;return flagsfail?-1:0;}
static void *nfq_nfnlh(struct nfq_handle *h){return h;}
static unsigned nfnl_rcvbufsiz(void *h,unsigned n){assert(h==&h0);return n*2;}
static int nfq_fd(struct nfq_handle *h){assert(h==&h0);return 1;}
/* PATCHED_NFQ_FUNCTIONS */
int main(void){
    struct nfq_handle *h=NULL;struct nfq_q_handle *q=NULL;struct nfq_cb_data cb={0};
    flagsfail=1;
    assert(!nfq_init(&h,&q,&cb));assert(!h&&!q);assert(destroy_count==1&&close_count==1&&flag_count==1&&!pf_count);
    flagsfail=0;conflict=1;
    assert(!nfq_init(&h,&q,&cb));assert(!h&&!q);assert(destroy_count==1&&close_count==2&&flag_count==1&&!pf_count);
    conflict=0;
    assert(nfq_init(&h,&q,&cb));assert(h==&h0&&q==&q0);assert(flag_count==2&&!pf_count);
    nfq_deinit(&h,&q);assert(!h&&!q&&destroy_count==2&&close_count==3);
    puts("Pinned Android NFQUEUE patch: no family bind/unbind, fail-open required, collision cleanup passed");
    return 0;
}
