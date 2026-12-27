#pragma once
#ifndef _GNU_SOURCE
#error "define _GNU_SOURCE before the first include"
#endif
#include <sched.h>
#include <stdio.h>

/* The calling thread, and the ones that tinyasr starts from it, stay on the fastest cores: the same words in two thirds of the time.
 * If Android does not allow it, everything goes on as it was. */
static inline void pin_to_fastest(void) {
    int cap[64] = {0}, n = 0, max = 0;
    for (; n < 64; n++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (!f) break;
        if (fscanf(f, "%d", &cap[n]) != 1) cap[n] = 0;
        fclose(f);
        if (cap[n] > max) max = cap[n];
    }
    cpu_set_t set;
    CPU_ZERO(&set);
    int big = 0;
    for (int i = 0; i < n; i++) if (max && cap[i] == max) { CPU_SET(i, &set); big++; }
    if (big >= 2) sched_setaffinity(0, sizeof set, &set);
}
