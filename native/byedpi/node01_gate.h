/* NODE01 constrained, authenticated local SOCKS5 gate for the pinned core.
 * Included only by our builder. No arbitrary upstream CLI, raw logs or UDP. */
#ifndef NODE01_GATE_H
#define NODE01_GATE_H
#include <stdint.h>
#include <stddef.h>
extern char node01_password[65];
extern char node01_host[254];
extern char node01_username[40];
extern int node01_profile;
extern unsigned short node01_test_port;
int node01_boot(int argc, char **argv);
int node01_target(const void *raw, size_t n, unsigned int ip, unsigned short port);
int node01_equal(const unsigned char *,const char *,size_t);
#endif
