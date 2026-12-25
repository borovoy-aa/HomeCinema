#include "node01_pin_gate.h"
#include <assert.h>
#include <pthread.h>
#include <stdio.h>
static node01_pin_gate_t concurrent;
static unsigned int wins;
static void *attempt(void *arg){
    uintptr_t owner=(uintptr_t)arg;
    if(node01_pin_gate_issue(&concurrent,owner,1000))__atomic_fetch_add(&wins,1,__ATOMIC_RELAXED);
    return NULL;
}
int main(void){
    node01_pin_gate_t g={0};
    assert(!node01_pin_gate_live(&g,1,1000));
    assert(!node01_pin_gate_issue(&g,0,1000));
    assert(!node01_pin_gate_issue(&g,1,0));
    assert(node01_pin_gate_issue(&g,1,1000));
    assert(node01_pin_gate_live(&g,1,1000));
    assert(!node01_pin_gate_live(&g,2,1000));
    assert(!node01_pin_gate_issue(&g,1,2000));
    assert(!node01_pin_gate_issue(&g,2,2000));
    assert(!node01_pin_gate_live(&g,1,999));
    assert(node01_pin_gate_live(&g,1,60999));
    assert(!node01_pin_gate_live(&g,1,61000));
    node01_pin_gate_consume(&g,2);assert(__atomic_load_n(&g.state,__ATOMIC_ACQUIRE)==2);
    node01_pin_gate_consume(&g,1);assert(!node01_pin_gate_live(&g,1,2000));
    assert(!node01_pin_gate_issue(&g,2,3000));
    node01_pin_gate_t claim={0};assert(node01_pin_gate_issue(&claim,1,1000));assert(!node01_pin_gate_claim(&claim,2,1001));assert(node01_pin_gate_claim(&claim,1,60999));assert(!node01_pin_gate_claim(&claim,1,60999));
    node01_pin_gate_t stale={0};assert(node01_pin_gate_issue(&stale,1,1000));assert(!node01_pin_gate_claim(&stale,1,61000));
    node01_pin_gate_t trusted={0};node01_pin_gate_close(&trusted);assert(!node01_pin_gate_issue(&trusted,1,1000));
    pthread_t t[16];for(uintptr_t i=1;i<=16;i++)assert(!pthread_create(&t[i-1],NULL,attempt,(void*)i));
    for(int i=0;i<16;i++)assert(!pthread_join(t[i],NULL));
    assert(wins==1&&node01_pin_gate_live(&concurrent,concurrent.owner,1000));
    assert(!node01_pin_gate_live(&concurrent,concurrent.owner,61000));
    puts("Native PIN guard: 16 concurrent requests one winner, exact connection, no replay/extension, expiry and trusted closure");
}
