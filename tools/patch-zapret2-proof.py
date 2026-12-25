"""Exact pinned source adaptation proof; does not execute privileged code."""
from pathlib import Path
import sys

def patch(path):
    original=path.read_text()
    old_family="\t// linux 3.8 - bind calls are NOOP.  linux 3.8- - secondary bind to AF_INET6 will fail\n\t// old kernels seem to require both binds to ipv4 and ipv6. may not work without unbind\n\n\tDLOG_CONDUP(\"unbinding existing nf_queue handler for AF_INET (if any)\\n\");\n\tif (nfq_unbind_pf(*h, AF_INET) < 0) {\n\t\tDLOG_PERROR(\"nfq_unbind_pf(AF_INET)\");\n\t\tgoto exiterr;\n\t}\n\n\tDLOG_CONDUP(\"binding nfnetlink_queue as nf_queue handler for AF_INET\\n\");\n\tif (nfq_bind_pf(*h, AF_INET) < 0) {\n\t\tDLOG_PERROR(\"nfq_bind_pf(AF_INET)\");\n\t\tgoto exiterr;\n\t}\n\n\tDLOG_CONDUP(\"unbinding existing nf_queue handler for AF_INET6 (if any)\\n\");\n\tif (nfq_unbind_pf(*h, AF_INET6) < 0) {\n\t\tDLOG_PERROR(\"nfq_unbind_pf(AF_INET6)\");\n\t}\n\n\tDLOG_CONDUP(\"binding nfnetlink_queue as nf_queue handler for AF_INET6\\n\");\n\tif (nfq_bind_pf(*h, AF_INET6) < 0) {\n\t\tDLOG_PERROR(\"nfq_bind_pf(AF_INET6)\");\n\t}\n"
    new_family="#ifndef __ANDROID__\n\t// linux 3.8 - bind calls are NOOP.  linux 3.8- - secondary bind to AF_INET6 will fail\n\t// old kernels seem to require both binds to ipv4 and ipv6. may not work without unbind\n\n\tDLOG_CONDUP(\"unbinding existing nf_queue handler for AF_INET (if any)\\n\");\n\tif (nfq_unbind_pf(*h, AF_INET) < 0) {\n\t\tDLOG_PERROR(\"nfq_unbind_pf(AF_INET)\");\n\t\tgoto exiterr;\n\t}\n\n\tDLOG_CONDUP(\"binding nfnetlink_queue as nf_queue handler for AF_INET\\n\");\n\tif (nfq_bind_pf(*h, AF_INET) < 0) {\n\t\tDLOG_PERROR(\"nfq_bind_pf(AF_INET)\");\n\t\tgoto exiterr;\n\t}\n\n\tDLOG_CONDUP(\"unbinding existing nf_queue handler for AF_INET6 (if any)\\n\");\n\tif (nfq_unbind_pf(*h, AF_INET6) < 0) {\n\t\tDLOG_PERROR(\"nfq_unbind_pf(AF_INET6)\");\n\t}\n\n\tDLOG_CONDUP(\"binding nfnetlink_queue as nf_queue handler for AF_INET6\\n\");\n\tif (nfq_bind_pf(*h, AF_INET6) < 0) {\n\t\tDLOG_PERROR(\"nfq_bind_pf(AF_INET6)\");\n\t}\n#endif /* Android uses only the dedicated queue; no family handler mutation. */\n"
    old_flags="\t// accept packets if they cant be handled\n\tif (nfq_set_queue_flags(*qh, NFQA_CFG_F_FAIL_OPEN, NFQA_CFG_F_FAIL_OPEN))\n\t{\n\t\tDLOG_ERR(\"can't set queue flags. its OK on linux <3.6\\n\");\n\t\t// dot not fail. not supported in old linuxes <3.6 \n\t}\n"
    new_flags="\t// accept packets if they cant be handled\n\tif (nfq_set_queue_flags(*qh, NFQA_CFG_F_FAIL_OPEN, NFQA_CFG_F_FAIL_OPEN))\n\t{\n\t\tDLOG_ERR(\"can't set queue flags. its OK on linux <3.6\\n\");\n\t\t#ifdef __ANDROID__\n\t\tgoto exiterr; /* Android lease must never proceed without kernel fail-open. */\n\t\t#endif\n\t}\n"
    if original.count(old_family)!=1 or original.count(old_flags)!=1:
        raise ValueError("upstream source mismatch")
    modified=original.replace(old_family,new_family).replace(old_flags,new_flags)
    path.write_text(modified)
    return modified

if __name__=="__main__":
    patch(Path(sys.argv[1]))
