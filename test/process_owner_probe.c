#include <signal.h>
#include <sys/prctl.h>
#include <unistd.h>
#include <stdio.h>
int main(void){
    pid_t p=getppid();
    if(p<=1||prctl(PR_SET_PDEATHSIG,SIGKILL)!=0||getppid()!=p)return 2;
    if(signal(SIGALRM,SIG_DFL)==SIG_ERR)return 3;
    alarm(15);
    puts("READY");fflush(stdout);
    for(;;)pause();
}
