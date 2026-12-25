/* GPL-3.0-or-later: one visible PIN challenge per explicitly activated receiver.
 * The owning connection cannot transfer or refresh its challenge. No global
 * reusable PIN. Only bounded monotonic authorization; no identity/content. */
#ifndef NODE01_PIN_GATE_H
#define NODE01_PIN_GATE_H
#include <stdint.h>
#include <stdbool.h>
#include <time.h>
#define NODE01_PIN_TTL_MS UINT64_C(60000)
typedef struct {
    unsigned int state; /* 0 never issued, 1 reservation, 2 active, 3 consumed */
    uintptr_t owner;
    uint64_t deadline;
} node01_pin_gate_t;
static inline uint64_t node01_pin_now(void){
    struct timespec t;
    if(clock_gettime(CLOCK_MONOTONIC,&t)!=0||t.tv_sec<0)return 0;
    if((uint64_t)t.tv_sec>(UINT64_MAX-NODE01_PIN_TTL_MS)/1000)return 0;
    return (uint64_t)t.tv_sec*1000+(uint64_t)t.tv_nsec/1000000;
}
static inline bool node01_pin_gate_issue(node01_pin_gate_t *g,uintptr_t owner,uint64_t now){
    unsigned int expected=0;
    if(!g||!owner||!now||now>UINT64_MAX-NODE01_PIN_TTL_MS||
       !__atomic_compare_exchange_n(&g->state,&expected,1,false,__ATOMIC_ACQ_REL,__ATOMIC_ACQUIRE))return false;
    g->owner=owner;g->deadline=now+NODE01_PIN_TTL_MS;
    expected=1;return __atomic_compare_exchange_n(&g->state,&expected,2,false,__ATOMIC_RELEASE,__ATOMIC_RELAXED);
}
static inline bool node01_pin_gate_live(const node01_pin_gate_t *g,uintptr_t owner,uint64_t now){
    return g&&owner&&now&&__atomic_load_n(&g->state,__ATOMIC_ACQUIRE)==2&&
        g->owner==owner&&now<g->deadline&&g->deadline-now<=NODE01_PIN_TTL_MS;
}
static inline bool node01_pin_gate_claim(node01_pin_gate_t *g,uintptr_t owner,uint64_t now){
    if(!node01_pin_gate_live(g,owner,now))return false;
    unsigned int expected=2;
    return __atomic_compare_exchange_n(&g->state,&expected,3,false,__ATOMIC_ACQ_REL,__ATOMIC_ACQUIRE);
}
static inline void node01_pin_gate_consume(node01_pin_gate_t *g,uintptr_t owner){
    if(g&&owner&&__atomic_load_n(&g->state,__ATOMIC_ACQUIRE)==2&&g->owner==owner){
        unsigned int expected=2;
        (void)__atomic_compare_exchange_n(&g->state,&expected,3,false,__ATOMIC_ACQ_REL,__ATOMIC_ACQUIRE);
    }
}
/* A valid trusted-key session prevents a later untrusted PIN prompt from
 * taking over this visible receiver activation. */
static inline void node01_pin_gate_close(node01_pin_gate_t *g){
    if(g)(void)__atomic_exchange_n(&g->state,3,__ATOMIC_ACQ_REL);
}
#endif
