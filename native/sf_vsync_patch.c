#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ptrace.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

/*
 * op16_sf_vsync_patch — Runtime zero-reboot VSyncPredictor fix for OnePlus 16 (ColorOS 17) 200 Hz DDIC OC.
 *
 * Patches 3 exact spots (4 instructions) in SurfaceFlinger's VSyncPredictor::addVsyncTimestamp():
 *   1. Ordinal regression divider (0x353edc):
 *        ldr x2, [x14, #0x20]  (0xf94011c2, static DT idealPeriod 5.405 ms)
 *     -> ldr x2, [x20, #0x18]  (0xf9400e82, learned mRateMap[idealPeriod].slope 5.008 ms)
 *      Eliminates the 7-frame ordinal wrap sawtooth above 189.4 Hz and keeps ordinals exact across pauses.
 *
 *   2. validate() modulo outlier check (0x35327c):
 *        b.ls reject           (0x54006a89, rejects valid 200 Hz fences after 3..10 frame pauses)
 *     -> nop                   (0xd503201f)
 *      Eliminates slow-scroll VSyncReactor resets while preserving duplicate/age/slope-bounds guards.
 *
 *   3. Circular history window cap (0x353434 & 0x35343c):
 *        ldr x10, [x19, #0x28] (0xf940166a, mHistorySize=20) -> mov x10, #6 (0xd28000ca)
 *        b.ne push_back        (0x54000101)                  -> b.lo push_back (0x54000103)
 *      With 6 samples (5 intervals = 25 ms @ 200 Hz, 27 ms @ 185 Hz), both 185->200 and 200->185
 *      in-place DDIC transitions + screen-wake transitions stay inside +/-0.5 frame ordinal margin
 *      and self-converge cleanly in ~30 ms with zero DRM mode bounce and zero flicker.
 *
 * Uses PTRACE_PEEKTEXT / PTRACE_POKETEXT so Linux ARM64 kernel handles CoW + __flush_icache_range cleanly.
 * Supports fast known-offset lookup + unique-pattern disk scan fallback for ColorOS 17 OTA resilience.
 * 100% lossless revert via --revert.
 */

#define SF_BIN_PATH "/system/bin/surfaceflinger"

/* Known offsets on OnePlus 16 ColorOS 17 (PYB110) */
#define DEF_OFF_ORDINAL  0x353edcULL
#define DEF_OFF_VALIDATE 0x35327cULL
#define DEF_OFF_HISTORY  0x353434ULL

/* Site 1: ordinal divisor */
#define ORD_PREV1  0x540000acU /* b.gt +0x14 */
#define ORD_ORIG   0xf94011c2U /* ldr x2, [x14, #0x20] */
#define ORD_PATCH  0xf9400e82U /* ldr x2, [x20, #0x18] */
#define ORD_NEXT1  0xb40000c2U /* cbz x2, +0x18 */
#define ORD_NEXT2  0x8b42fc43U /* add x3, x2, x2, lsr #63 */
#define ORD_NEXT3  0x9341fc63U /* asr x3, x3, #1 */

/* Site 2: validate() modulo reject */
#define VAL_PREV4  0xf9401e6bU /* ldr x11, [x19, #0x38] */
#define VAL_PREV3  0xcb0b01acU /* sub x12, x13, x11 */
#define VAL_PREV2  0xeb0b02dfU /* cmp x22, x11 */
#define VAL_PREV1  0xfa4c22c2U /* ccmp x22, x12, #2, hs */
#define VAL_BLS_MASK 0xff00001fU
#define VAL_BLS_VAL  0x54000009U /* b.ls <imm19> */
#define VAL_PATCH  0xd503201fU /* nop */
#define VAL_NEXT1  0x9100210dU /* add x13, x8, #0x8 */

/* Site 3: mHistorySize cap (6 samples) */
#define HIST_ORIG0  0xf940166aU /* ldr x10, [x19, #0x28] */
#define HIST_PATCH0 0xd28000caU /* mov x10, #6 */
#define HIST_MID1   0xeb0a013fU /* cmp x9, x10 */
#define HIST_ORIG2  0x54000101U /* b.ne +0x20 */
#define HIST_PATCH2 0x54000103U /* b.lo +0x20 */
#define HIST_NEXT3  0xf940566aU /* ldr x10, [x19, #0xa8] */
#define HIST_NEXT4  0x9100054aU /* add x10, x10, #1 */
#define HIST_NEXT5  0x9ac9094bU /* udiv x11, x10, x9 */

static pid_t find_surfaceflinger_pid(void) {
    DIR *dir = opendir("/proc");
    if (!dir) return -1;
    struct dirent *ent;
    pid_t found = -1;
    while ((ent = readdir(dir)) != NULL) {
        if (ent->d_name[0] < '0' || ent->d_name[0] > '9') continue;
        char path[128], buf[256];
        snprintf(path, sizeof(path), "/proc/%s/cmdline", ent->d_name);
        FILE *f = fopen(path, "r");
        if (!f) continue;
        size_t n = fread(buf, 1, sizeof(buf) - 1, f);
        fclose(f);
        if (n > 0) {
            buf[n] = '\0';
            if (strcmp(buf, SF_BIN_PATH) == 0 || strcmp(buf, "surfaceflinger") == 0) {
                found = (pid_t)atoi(ent->d_name);
                break;
            }
        }
    }
    closedir(dir);
    return found;
}

static int find_sf_exec_map(pid_t pid, uint64_t *out_base, uint64_t *out_ex_start,
                            uint64_t *out_ex_end, uint64_t *out_ex_off) {
    char path[128], line[512];
    snprintf(path, sizeof(path), "/proc/%d/maps", (int)pid);
    FILE *f = fopen(path, "r");
    if (!f) return -1;
    int got_exec = 0;
    while (fgets(line, sizeof(line), f)) {
        if (!strstr(line, SF_BIN_PATH)) continue;
        unsigned long long start = 0, end = 0, off = 0;
        char perms[8] = {0};
        if (sscanf(line, "%llx-%llx %7s %llx", &start, &end, perms, &off) == 4) {
            if (perms[2] == 'x') {
                *out_base = (uint64_t)(start - off);
                *out_ex_start = (uint64_t)start;
                *out_ex_end = (uint64_t)end;
                *out_ex_off = (uint64_t)off;
                got_exec = 1;
                break;
            }
        }
    }
    fclose(f);
    return got_exec ? 0 : -1;
}

static int read_disk_u32(uint64_t file_off, uint32_t *out) {
    FILE *f = fopen(SF_BIN_PATH, "rb");
    if (!f) return -1;
    if (fseeko(f, (off_t)file_off, SEEK_SET) != 0) {
        fclose(f);
        return -1;
    }
    uint32_t v = 0;
    size_t n = fread(&v, 1, sizeof(v), f);
    fclose(f);
    if (n != sizeof(v)) return -1;
    *out = v;
    return 0;
}

static int scan_disk_for_sites(uint64_t ex_off, uint64_t ex_len,
                               uint64_t *off_ord, uint64_t *off_val,
                               uint64_t *off_hist, uint32_t *val_orig_out) {
    FILE *f = fopen(SF_BIN_PATH, "rb");
    if (!f) return -1;
    if (fseeko(f, (off_t)ex_off, SEEK_SET) != 0) {
        fclose(f);
        return -1;
    }
    uint32_t *buf = (uint32_t *)malloc((size_t)ex_len);
    if (!buf) {
        fclose(f);
        return -1;
    }
    size_t nread = fread(buf, 1, (size_t)ex_len, f);
    fclose(f);
    size_t nwords = nread / 4;
    if (nwords < 16) {
        free(buf);
        return -1;
    }

    int c_ord = 0, c_val = 0, c_hist = 0;
    uint64_t m_ord = 0, m_val = 0, m_hist = 0;
    uint32_t m_val_orig = 0;

    for (size_t i = 4; i + 6 < nwords; i++) {
        uint32_t w = buf[i];
        if (w == ORD_ORIG && buf[i - 1] == ORD_PREV1 &&
            buf[i + 1] == ORD_NEXT1 && buf[i + 2] == ORD_NEXT2 && buf[i + 3] == ORD_NEXT3) {
            c_ord++;
            m_ord = ex_off + (uint64_t)i * 4ULL;
        }
        if ((w & VAL_BLS_MASK) == VAL_BLS_VAL &&
            buf[i - 4] == VAL_PREV4 && buf[i - 3] == VAL_PREV3 &&
            buf[i - 2] == VAL_PREV2 && buf[i - 1] == VAL_PREV1 &&
            buf[i + 1] == VAL_NEXT1) {
            c_val++;
            m_val = ex_off + (uint64_t)i * 4ULL;
            m_val_orig = w;
        }
        if (w == HIST_ORIG0 && buf[i + 1] == HIST_MID1 && buf[i + 2] == HIST_ORIG2 &&
            buf[i + 3] == HIST_NEXT3 && buf[i + 4] == HIST_NEXT4 && buf[i + 5] == HIST_NEXT5) {
            c_hist++;
            m_hist = ex_off + (uint64_t)i * 4ULL;
        }
    }

    free(buf);
    if (c_ord != 1 || c_val != 1 || c_hist != 1) {
        fprintf(stderr, "ERR: disk scan counts ord=%d val=%d hist=%d (expected 1/1/1)\n",
                c_ord, c_val, c_hist);
        return -1;
    }
    *off_ord = m_ord;
    *off_val = m_val;
    *off_hist = m_hist;
    *val_orig_out = m_val_orig;
    return 0;
}

static int peek_u32(pid_t pid, uint64_t addr, uint32_t *out) {
    uint64_t aligned = addr & ~7ULL;
    errno = 0;
    long word = ptrace(PTRACE_PEEKTEXT, pid, (void *)(uintptr_t)aligned, NULL);
    if (word == -1L && errno != 0) return -1;
    uint64_t u = (uint64_t)word;
    *out = (addr & 4ULL) ? (uint32_t)(u >> 32) : (uint32_t)(u & 0xffffffffU);
    return 0;
}

static int poke_u32(pid_t pid, uint64_t addr, uint32_t val) {
    uint64_t aligned = addr & ~7ULL;
    errno = 0;
    long word = ptrace(PTRACE_PEEKTEXT, pid, (void *)(uintptr_t)aligned, NULL);
    if (word == -1L && errno != 0) return -1;
    uint64_t u = (uint64_t)word;
    if (addr & 4ULL) {
        u = (u & 0x00000000ffffffffULL) | ((uint64_t)val << 32);
    } else {
        u = (u & 0xffffffff00000000ULL) | (uint64_t)val;
    }
    if (ptrace(PTRACE_POKETEXT, pid, (void *)(uintptr_t)aligned, (void *)(uintptr_t)u) != 0) {
        return -1;
    }
    uint32_t verify = 0;
    if (peek_u32(pid, addr, &verify) != 0 || verify != val) {
        return -1;
    }
    return 0;
}

/* Returns: 0=stock, 1=patched, <0=mismatch */
static int check_ordinal_ctx(pid_t pid, uint64_t addr, uint32_t *cur_out) {
    uint32_t p1 = 0, cur = 0, n1 = 0, n2 = 0, n3 = 0;
    if (peek_u32(pid, addr - 4, &p1) || peek_u32(pid, addr, &cur) ||
        peek_u32(pid, addr + 4, &n1) || peek_u32(pid, addr + 8, &n2) ||
        peek_u32(pid, addr + 12, &n3)) {
        return -1;
    }
    *cur_out = cur;
    if (p1 != ORD_PREV1 || n1 != ORD_NEXT1 || n2 != ORD_NEXT2 || n3 != ORD_NEXT3) return -2;
    if (cur == ORD_ORIG) return 0;
    if (cur == ORD_PATCH) return 1;
    return -3;
}

static int check_validate_ctx(pid_t pid, uint64_t addr, uint32_t disk_orig, uint32_t *cur_out) {
    uint32_t p4 = 0, p3 = 0, p2 = 0, p1 = 0, cur = 0, n1 = 0;
    if (peek_u32(pid, addr - 16, &p4) || peek_u32(pid, addr - 12, &p3) ||
        peek_u32(pid, addr - 8, &p2) || peek_u32(pid, addr - 4, &p1) ||
        peek_u32(pid, addr, &cur) || peek_u32(pid, addr + 4, &n1)) {
        return -1;
    }
    *cur_out = cur;
    if (p4 != VAL_PREV4 || p3 != VAL_PREV3 || p2 != VAL_PREV2 ||
        p1 != VAL_PREV1 || n1 != VAL_NEXT1) {
        return -2;
    }
    if ((disk_orig & VAL_BLS_MASK) != VAL_BLS_VAL) return -4;
    if (cur == disk_orig) return 0;
    if (cur == VAL_PATCH) return 1;
    return -3;
}

/* Returns: 0=stock, 1=patched, 2=partial, <0=mismatch */
static int check_history_ctx(pid_t pid, uint64_t addr, uint32_t *cur0_out, uint32_t *cur2_out) {
    uint32_t w0 = 0, w1 = 0, w2 = 0, w3 = 0, w4 = 0, w5 = 0;
    if (peek_u32(pid, addr, &w0) || peek_u32(pid, addr + 4, &w1) ||
        peek_u32(pid, addr + 8, &w2) || peek_u32(pid, addr + 12, &w3) ||
        peek_u32(pid, addr + 16, &w4) || peek_u32(pid, addr + 20, &w5)) {
        return -1;
    }
    *cur0_out = w0;
    *cur2_out = w2;
    if (w1 != HIST_MID1 || w3 != HIST_NEXT3 || w4 != HIST_NEXT4 || w5 != HIST_NEXT5) return -2;
    int s0 = (w0 == HIST_ORIG0) ? 0 : (w0 == HIST_PATCH0 ? 1 : -3);
    int s2 = (w2 == HIST_ORIG2) ? 0 : (w2 == HIST_PATCH2 ? 1 : -3);
    if (s0 < 0 || s2 < 0) return -3;
    if (s0 == 0 && s2 == 0) return 0;
    if (s0 == 1 && s2 == 1) return 1;
    return 2;
}

int main(int argc, char **argv) {
    int mode = 0; /* 0=status, 1=apply, 2=revert */
    if (argc >= 2) {
        if (strcmp(argv[1], "--apply") == 0) mode = 1;
        else if (strcmp(argv[1], "--revert") == 0) mode = 2;
        else if (strcmp(argv[1], "--status") == 0) mode = 0;
        else {
            fprintf(stderr, "Usage: %s [--status|--apply|--revert]\n", argv[0]);
            return 2;
        }
    }

    pid_t pid = find_surfaceflinger_pid();
    if (pid <= 0) {
        fprintf(stderr, "ERR: surfaceflinger process not found\n");
        return 1;
    }

    uint64_t base = 0, ex_start = 0, ex_end = 0, ex_off = 0;
    if (find_sf_exec_map(pid, &base, &ex_start, &ex_end, &ex_off) != 0) {
        fprintf(stderr, "ERR: failed to locate %s exec mapping for pid %d\n", SF_BIN_PATH, (int)pid);
        return 1;
    }

    /* Try fast static offsets first; fall back to full disk scan if shifted by OTA */
    uint64_t off_ord = DEF_OFF_ORDINAL;
    uint64_t off_val = DEF_OFF_VALIDATE;
    uint64_t off_hist = DEF_OFF_HISTORY;
    uint32_t val_orig = 0;
    int used_scan = 0;

    if (read_disk_u32(off_val, &val_orig) != 0 || (val_orig & VAL_BLS_MASK) != VAL_BLS_VAL) {
        if (scan_disk_for_sites(ex_off, ex_end - ex_start, &off_ord, &off_val, &off_hist, &val_orig) != 0) {
            return 3;
        }
        used_scan = 1;
    }

    if (ptrace(PTRACE_ATTACH, pid, NULL, NULL) != 0) {
        fprintf(stderr, "ERR: PTRACE_ATTACH pid %d failed: %s\n", (int)pid, strerror(errno));
        return 1;
    }

    int status = 0;
    if (waitpid(pid, &status, 0) < 0) {
        fprintf(stderr, "ERR: waitpid failed: %s\n", strerror(errno));
        ptrace(PTRACE_DETACH, pid, NULL, NULL);
        return 1;
    }

    uint64_t addr_ord = base + off_ord;
    uint64_t addr_val = base + off_val;
    uint64_t addr_hist = base + off_hist;

    uint32_t cur_ord = 0, cur_val = 0, cur_h0 = 0, cur_h2 = 0;
    int st_ord = check_ordinal_ctx(pid, addr_ord, &cur_ord);
    int st_val = check_validate_ctx(pid, addr_val, val_orig, &cur_val);
    int st_hist = check_history_ctx(pid, addr_hist, &cur_h0, &cur_h2);

    if ((st_ord < 0 || st_val < 0 || st_hist < 0) && !used_scan) {
        if (scan_disk_for_sites(ex_off, ex_end - ex_start, &off_ord, &off_val, &off_hist, &val_orig) == 0) {
            addr_ord = base + off_ord;
            addr_val = base + off_val;
            addr_hist = base + off_hist;
            st_ord = check_ordinal_ctx(pid, addr_ord, &cur_ord);
            st_val = check_validate_ctx(pid, addr_val, val_orig, &cur_val);
            st_hist = check_history_ctx(pid, addr_hist, &cur_h0, &cur_h2);
            used_scan = 1;
        }
    }

    int rc = 0;
    if (st_ord < 0 || st_val < 0 || st_hist < 0) {
        fprintf(stderr, "ERR: signature mismatch (unsupported build): ord=%d(0x%08x) val=%d(0x%08x) hist=%d(0x%08x/0x%08x)\n",
                st_ord, cur_ord, st_val, cur_val, st_hist, cur_h0, cur_h2);
        rc = 3;
    } else if (mode == 0) {
        const char *state = (st_ord == 1 && st_val == 1 && st_hist == 1) ? "PATCHED"
                          : (st_ord == 0 && st_val == 0 && st_hist == 0) ? "STOCK"
                          : "PARTIAL";
        printf("OK: %s pid=%d base=0x%llx ord=%s(0x%08x) val=%s(0x%08x) hist=%s(0x%08x/0x%08x) scan=%d\n",
               state, (int)pid, (unsigned long long)base,
               st_ord == 1 ? "PATCHED" : "STOCK", cur_ord,
               st_val == 1 ? "PATCHED" : "STOCK", cur_val,
               st_hist == 1 ? "PATCHED" : (st_hist == 0 ? "STOCK" : "PARTIAL"), cur_h0, cur_h2,
               used_scan);
    } else if (mode == 1) {
        if (st_ord == 1 && st_val == 1 && st_hist == 1) {
            printf("OK: ALREADY_PATCHED pid=%d base=0x%llx\n", (int)pid, (unsigned long long)base);
        } else {
            int e1 = (st_ord != 1) ? poke_u32(pid, addr_ord, ORD_PATCH) : 0;
            int e2 = (st_val != 1) ? poke_u32(pid, addr_val, VAL_PATCH) : 0;
            int e3 = (cur_h0 != HIST_PATCH0) ? poke_u32(pid, addr_hist, HIST_PATCH0) : 0;
            int e4 = (cur_h2 != HIST_PATCH2) ? poke_u32(pid, addr_hist + 8, HIST_PATCH2) : 0;
            if (e1 == 0 && e2 == 0 && e3 == 0 && e4 == 0) {
                printf("OK: APPLIED pid=%d base=0x%llx off=0x%llx/0x%llx/0x%llx scan=%d\n",
                       (int)pid, (unsigned long long)base,
                       (unsigned long long)off_ord, (unsigned long long)off_val,
                       (unsigned long long)off_hist, used_scan);
            } else {
                fprintf(stderr, "ERR: poke failed e1=%d e2=%d e3=%d e4=%d errno=%s\n",
                        e1, e2, e3, e4, strerror(errno));
                rc = 4;
            }
        }
    } else if (mode == 2) {
        if (st_ord == 0 && st_val == 0 && st_hist == 0) {
            printf("OK: ALREADY_STOCK pid=%d base=0x%llx\n", (int)pid, (unsigned long long)base);
        } else {
            int e1 = (st_ord != 0) ? poke_u32(pid, addr_ord, ORD_ORIG) : 0;
            int e2 = (st_val != 0) ? poke_u32(pid, addr_val, val_orig) : 0;
            int e3 = (cur_h0 != HIST_ORIG0) ? poke_u32(pid, addr_hist, HIST_ORIG0) : 0;
            int e4 = (cur_h2 != HIST_ORIG2) ? poke_u32(pid, addr_hist + 8, HIST_ORIG2) : 0;
            if (e1 == 0 && e2 == 0 && e3 == 0 && e4 == 0) {
                printf("OK: REVERTED pid=%d base=0x%llx\n", (int)pid, (unsigned long long)base);
            } else {
                fprintf(stderr, "ERR: revert failed e1=%d e2=%d e3=%d e4=%d errno=%s\n",
                        e1, e2, e3, e4, strerror(errno));
                rc = 4;
            }
        }
    }

    ptrace(PTRACE_DETACH, pid, NULL, NULL);
    return rc;
}
