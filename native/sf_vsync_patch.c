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
 * op16_sf_vsync_patch v2 — Runtime zero-reboot VSyncPredictor fix for DDIC OC:
 *   - OnePlus 16 (ColorOS 17, AA688): 185 -> 199.7 Hz (5.008 ms)
 *   - OnePlus 15 (OxygenOS/ColorOS 17, AA601): 165 -> 185.5 Hz (5.39 ms)
 *
 * Patches 4 exact sites in SurfaceFlinger's VSyncPredictor::addVsyncTimestamp():
 *   1. Ordinal regression divider (0x353edc on OP16 / 0x359498 on OP15):
 *        ldr x2, [x14, #0x20]  (0xf94011c2, static DT idealPeriod)
 *     -> ldr x2, [x20, #0x18]  (0xf9400e82, learned mRateMap[idealPeriod].slope)
 *      Eliminates the ordinal wrap sawtooth above +2.3% OC.
 *
 *   2. Rate-guarded validate() modulo check (0x353260..0x35327c on OP16 / 0x35881c..0x358838 on OP15):
 *      Keeps stock b.ls reject target INTACT for all stock low/mid modes (60/90/120/144 Hz,
 *      idealPeriod >= 6.291 ms = 0x600<<12) so ADFR / mode-switch phase glitches NEVER poison
 *      120/144 Hz into parasitic slopes, while bypassing the static-idealPeriod modulo reject
 *      ONLY on OC base modes (< 6.291 ms: 165 Hz / 185 Hz) to eliminate slow-scroll resets.
 *        -0x1c: mov w13, #100 (0x52800c8d)  -> mov w13, #50 (0x5280064d)
 *        -0x10: ldr x11, [x19,#0x38]        -> sub x22, x22, #10 (0xd1002ad6)
 *        -0x0c: sub x12, x13, x11           -> cmp x11, #0x600, lsl #12 (0xf158017f)
 *        -0x08: cmp x22, x11                -> ldr x11, [x19,#0x38] (0xf9401e6b, preserved for dup check)
 *        -0x04: ccmp x22, x12, #2, hs       -> ccmp x22, #30, #2, hs (0xfa5e2ac2)
 *        +0x00: stock b.ls (restored if upgrading from legacy v1 nop!)
 *
 *   3. Circular history window cap to 4 samples / 3 intervals (0x353434 / 0x3589f0):
 *        ldr x10, [x19, #0x28] (0xf940166a) -> mov x10, #4 (0xd280008a)
 *        b.ne +0x20            (0x54000101) -> b.lo +0x20  (0x54000103)
 *      With 4 samples (3 intervals), ANY jump within [-14%, +19%] (including direct 165 <-> 185.5 Hz
 *      -10.8%/+12.1% and 185 <-> 199.7 Hz -7.3%/+7.9%) stays well inside +/-0.5 frame ordinal margin
 *      with ZERO parasitic fixed-point attractors inside +/-20% and converges in ~16 ms.
 *
 *   4. Minimum prediction samples = 4 (0x35373c..0x35374c on OP16 / 0x358cf8..0x358d08 on OP15):
 *      Matches mMinimumSamplesForPrediction to 4 (both local reg x8 and live [x19, #0x30] under mMutex
 *      so needsMoreSamples() immediately disables HW VSync at 4 samples), without mutating mHistorySize.
 *        +0x00: b.ne <else>    (0x54....01) -> nop (0xd503201f)
 *        +0x04: ldr x8,[x19,#0x220]         -> mov x10, #4 (0xd280008a)
 *        +0x08: sub x9, x27, #1             -> str x10, [x19, #0x30] (0xf9001a6a)
 *        +0x0c: ldr x10,[x19,#0x30]         -> mov x8, #4 (0xd2800088)
 *        +0x10: sdiv x8, x9, x8             -> nop (0xd503201f)
 *
 * Seamlessly detects & upgrades legacy v1 (v2.8-v2.12) RAM patches in-place via --apply.
 * 100% lossless revert via --revert.
 */

#define SF_BIN_PATH "/system/bin/surfaceflinger"

/* Known offsets on OnePlus 16 ColorOS 17 (PYB110) */
#define DEF_OFF_ORDINAL  0x353edcULL
#define DEF_OFF_VALIDATE 0x35327cULL
#define DEF_OFF_HISTORY  0x353434ULL
#define DEF_OFF_MIN4     0x35373cULL

/* Site 1: ordinal divisor */
#define ORD_PREV1  0x540000acU /* b.gt +0x14 */
#define ORD_ORIG   0xf94011c2U /* ldr x2, [x14, #0x20] */
#define ORD_PATCH  0xf9400e82U /* ldr x2, [x20, #0x18] */
#define ORD_NEXT1  0xb40000c2U /* cbz x2, +0x18 */
#define ORD_NEXT2  0x8b42fc43U /* add x3, x2, x2, lsr #63 */
#define ORD_NEXT3  0x9341fc63U /* asr x3, x3, #1 */

/* Site 2: rate-guarded validate() modulo reject */
#define VAL_MOV100_ORIG 0x52800c8dU /* mov w13, #0x64 (100) */
#define VAL_MOV50_PATCH 0x5280064dU /* mov w13, #0x32 (50) */
#define VAL_MUL_ANCHOR  0x9b0d7d8cU /* mul x12, x12, x13 */
#define VAL_SDIV_ANCHOR 0x9acb0d96U /* sdiv x22, x12, x11 */
#define VAL_PREV4_ORIG  0xf9401e6bU /* ldr x11, [x19, #0x38] */
#define VAL_PREV3_ORIG  0xcb0b01acU /* sub x12, x13, x11 */
#define VAL_PREV2_ORIG  0xeb0b02dfU /* cmp x22, x11 */
#define VAL_PREV1_ORIG  0xfa4c22c2U /* ccmp x22, x12, #2, hs */
#define VAL_PREV4_PATCH 0xd1002ad6U /* sub x22, x22, #10 */
#define VAL_PREV3_PATCH 0xf158017fU /* cmp x11, #0x600, lsl #12 (6.291 ms) */
#define VAL_PREV2_PATCH 0xf9401e6bU /* ldr x11, [x19, #0x38] */
#define VAL_PREV1_PATCH 0xfa5e2ac2U /* ccmp x22, #30, #2, hs */
#define VAL_BLS_MASK    0xff00001fU
#define VAL_BLS_VAL     0x54000009U /* b.ls <imm19> */
#define VAL_LEGACY_NOP  0xd503201fU /* legacy v1 nop at +0x00 */
#define VAL_NEXT1       0x9100210dU /* add x13, x8, #0x8 */

/* Site 3: mHistorySize cap (4 samples = 3 intervals) */
#define HIST_ORIG0        0xf940166aU /* ldr x10, [x19, #0x28] */
#define HIST_LEGACY6      0xd28000caU /* legacy v1: mov x10, #6 */
#define HIST_PATCH0       0xd280008aU /* mov x10, #4 */
#define HIST_MID1         0xeb0a013fU /* cmp x9, x10 */
#define HIST_ORIG2        0x54000101U /* b.ne +0x20 */
#define HIST_PATCH2       0x54000103U /* b.lo +0x20 */
#define HIST_NEXT3        0xf940566aU /* ldr x10, [x19, #0xa8] */
#define HIST_NEXT4        0x9100054aU /* add x10, x10, #1 */
#define HIST_NEXT5        0x9ac9094bU /* udiv x11, x10, x9 */

/* Site 4: mMinimumSamplesForPrediction = 4 (at b.ne +0x00 .. sdiv +0x10) */
#define MIN4_PREV3        0x3948a268U /* ldrb w8, [x19, #0x228] */
#define MIN4_PREV2        0xf9003e7aU /* str x26, [x19, #0x78] */
#define MIN4_PREV1        0x7100051fU /* cmp w8, #1 */
#define MIN4_BNE_MASK     0xff00001fU
#define MIN4_BNE_VAL      0x54000001U /* b.ne <imm19> */
#define MIN4_ORIG1        0xf9411268U /* ldr x8, [x19, #0x220] */
#define MIN4_ORIG2        0xd1000769U /* sub x9, x27, #1 */
#define MIN4_ORIG3        0xf9401a6aU /* ldr x10, [x19, #0x30] */
#define MIN4_ORIG4        0x9ac80d28U /* sdiv x8, x9, x8 */
#define MIN4_PATCH0       0xd503201fU /* nop */
#define MIN4_PATCH1       0xd280008aU /* mov x10, #4 */
#define MIN4_PATCH2       0xf9001a6aU /* str x10, [x19, #0x30] */
#define MIN4_PATCH3       0xd2800088U /* mov x8, #4 */
#define MIN4_PATCH4       0xd503201fU /* nop */
#define MIN4_NEXT5        0x52800069U /* mov w9, #3 */
#define MIN4_NEXT6        0xf1000d1fU /* cmp x8, #3 */
#define MIN4_NEXT7        0x9a898108U /* csel x8, x8, x9, hi */
#define MIN4_NEXT8        0xeb0a011fU /* cmp x8, x10 */
#define MIN4_NEXT9        0x9a8a3108U /* csel x8, x8, x10, lo */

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
                               uint64_t *off_hist, uint64_t *off_min4,
                               uint32_t *val_orig_out, uint32_t *min4_orig_out) {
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
    if (nwords < 24) {
        free(buf);
        return -1;
    }

    int c_ord = 0, c_val = 0, c_hist = 0, c_min4 = 0;
    uint64_t m_ord = 0, m_val = 0, m_hist = 0, m_min4 = 0;
    uint32_t m_val_orig = 0, m_min4_orig = 0;

    for (size_t i = 8; i + 10 < nwords; i++) {
        uint32_t w = buf[i];
        if (w == ORD_ORIG && buf[i - 1] == ORD_PREV1 &&
            buf[i + 1] == ORD_NEXT1 && buf[i + 2] == ORD_NEXT2 && buf[i + 3] == ORD_NEXT3) {
            c_ord++;
            m_ord = ex_off + (uint64_t)i * 4ULL;
        }
        if ((w & VAL_BLS_MASK) == VAL_BLS_VAL &&
            buf[i - 7] == VAL_MOV100_ORIG && buf[i - 6] == VAL_MUL_ANCHOR &&
            buf[i - 5] == VAL_SDIV_ANCHOR && buf[i - 4] == VAL_PREV4_ORIG &&
            buf[i - 3] == VAL_PREV3_ORIG && buf[i - 2] == VAL_PREV2_ORIG &&
            buf[i - 1] == VAL_PREV1_ORIG && buf[i + 1] == VAL_NEXT1) {
            c_val++;
            m_val = ex_off + (uint64_t)i * 4ULL;
            m_val_orig = w;
        }
        if (w == HIST_ORIG0 && buf[i + 1] == HIST_MID1 && buf[i + 2] == HIST_ORIG2 &&
            buf[i + 3] == HIST_NEXT3 && buf[i + 4] == HIST_NEXT4 && buf[i + 5] == HIST_NEXT5) {
            c_hist++;
            m_hist = ex_off + (uint64_t)i * 4ULL;
        }
        if ((w & MIN4_BNE_MASK) == MIN4_BNE_VAL &&
            buf[i - 3] == MIN4_PREV3 && buf[i - 2] == MIN4_PREV2 && buf[i - 1] == MIN4_PREV1 &&
            buf[i + 1] == MIN4_ORIG1 && buf[i + 2] == MIN4_ORIG2 &&
            buf[i + 3] == MIN4_ORIG3 && buf[i + 4] == MIN4_ORIG4 &&
            buf[i + 5] == MIN4_NEXT5 && buf[i + 6] == MIN4_NEXT6 &&
            buf[i + 7] == MIN4_NEXT7 && buf[i + 8] == MIN4_NEXT8 &&
            buf[i + 9] == MIN4_NEXT9) {
            c_min4++;
            m_min4 = ex_off + (uint64_t)i * 4ULL;
            m_min4_orig = w;
        }
    }

    free(buf);
    if (c_ord != 1 || c_val != 1 || c_hist != 1 || c_min4 != 1) {
        fprintf(stderr, "ERR: disk scan counts ord=%d val=%d hist=%d min4=%d (expected 1/1/1/1)\n",
                c_ord, c_val, c_hist, c_min4);
        return -1;
    }
    *off_ord = m_ord;
    *off_val = m_val;
    *off_hist = m_hist;
    *off_min4 = m_min4;
    *val_orig_out = m_val_orig;
    *min4_orig_out = m_min4_orig;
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

/* Returns: 0=stock, 1=patched(v2), 2=partial/legacy(v1), <0=mismatch */
static int check_validate_ctx(pid_t pid, uint64_t addr, uint32_t disk_orig, uint32_t *cur_out) {
    uint32_t m = 0, mul = 0, sdiv = 0, p4 = 0, p3 = 0, p2 = 0, p1 = 0, bls = 0, n1 = 0;
    if (peek_u32(pid, addr - 28, &m) || peek_u32(pid, addr - 24, &mul) ||
        peek_u32(pid, addr - 20, &sdiv) || peek_u32(pid, addr - 16, &p4) ||
        peek_u32(pid, addr - 12, &p3) || peek_u32(pid, addr - 8, &p2) ||
        peek_u32(pid, addr - 4, &p1) || peek_u32(pid, addr, &bls) ||
        peek_u32(pid, addr + 4, &n1)) {
        return -1;
    }
    *cur_out = bls;
    if (mul != VAL_MUL_ANCHOR || sdiv != VAL_SDIV_ANCHOR || n1 != VAL_NEXT1) return -2;
    if ((disk_orig & VAL_BLS_MASK) != VAL_BLS_VAL) return -4;

    int is_stock_body = (m == VAL_MOV100_ORIG && p4 == VAL_PREV4_ORIG && p3 == VAL_PREV3_ORIG &&
                         p2 == VAL_PREV2_ORIG && p1 == VAL_PREV1_ORIG);
    int is_v2_body = (m == VAL_MOV50_PATCH && p4 == VAL_PREV4_PATCH && p3 == VAL_PREV3_PATCH &&
                      p2 == VAL_PREV2_PATCH && p1 == VAL_PREV1_PATCH);

    if (is_stock_body && bls == disk_orig) return 0;
    if (is_v2_body && bls == disk_orig) return 1;
    if (is_stock_body && bls == VAL_LEGACY_NOP) return 2;
    if ((is_stock_body || is_v2_body) && (bls == disk_orig || bls == VAL_LEGACY_NOP)) return 2;
    return -3;
}

/* Returns: 0=stock, 1=patched(N=4), 2=partial/legacy(N=6), <0=mismatch */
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
    int s0 = (w0 == HIST_ORIG0) ? 0 : (w0 == HIST_PATCH0 ? 1 : (w0 == HIST_LEGACY6 ? 2 : -3));
    int s2 = (w2 == HIST_ORIG2) ? 0 : (w2 == HIST_PATCH2 ? 1 : -3);
    if (s0 < 0 || s2 < 0) return -3;
    if (s0 == 0 && s2 == 0) return 0;
    if (s0 == 1 && s2 == 1) return 1;
    return 2;
}

/* Returns: 0=stock, 1=patched(N=4), 2=partial, <0=mismatch */
static int check_min4_ctx(pid_t pid, uint64_t addr, uint32_t disk_bne, uint32_t *cur0_out) {
    uint32_t p3 = 0, p2 = 0, p1 = 0;
    uint32_t w0 = 0, w1 = 0, w2 = 0, w3 = 0, w4 = 0;
    uint32_t n5 = 0, n6 = 0, n7 = 0, n8 = 0, n9 = 0;
    if (peek_u32(pid, addr - 12, &p3) || peek_u32(pid, addr - 8, &p2) ||
        peek_u32(pid, addr - 4, &p1) || peek_u32(pid, addr, &w0) ||
        peek_u32(pid, addr + 4, &w1) || peek_u32(pid, addr + 8, &w2) ||
        peek_u32(pid, addr + 12, &w3) || peek_u32(pid, addr + 16, &w4) ||
        peek_u32(pid, addr + 20, &n5) || peek_u32(pid, addr + 24, &n6) ||
        peek_u32(pid, addr + 28, &n7) || peek_u32(pid, addr + 32, &n8) ||
        peek_u32(pid, addr + 36, &n9)) {
        return -1;
    }
    *cur0_out = w0;
    if (p3 != MIN4_PREV3 || p2 != MIN4_PREV2 || p1 != MIN4_PREV1 ||
        n5 != MIN4_NEXT5 || n6 != MIN4_NEXT6 || n7 != MIN4_NEXT7 ||
        n8 != MIN4_NEXT8 || n9 != MIN4_NEXT9) {
        return -2;
    }
    if ((disk_bne & MIN4_BNE_MASK) != MIN4_BNE_VAL) return -4;
    int is_stock = (w0 == disk_bne && w1 == MIN4_ORIG1 && w2 == MIN4_ORIG2 &&
                    w3 == MIN4_ORIG3 && w4 == MIN4_ORIG4);
    int is_patch = (w0 == MIN4_PATCH0 && w1 == MIN4_PATCH1 && w2 == MIN4_PATCH2 &&
                    w3 == MIN4_PATCH3 && w4 == MIN4_PATCH4);
    if (is_stock) return 0;
    if (is_patch) return 1;
    int valid_partial = ((w0 == disk_bne || w0 == MIN4_PATCH0) &&
                         (w1 == MIN4_ORIG1 || w1 == MIN4_PATCH1) &&
                         (w2 == MIN4_ORIG2 || w2 == MIN4_PATCH2) &&
                         (w3 == MIN4_ORIG3 || w3 == MIN4_PATCH3) &&
                         (w4 == MIN4_ORIG4 || w4 == MIN4_PATCH4));
    return valid_partial ? 2 : -3;
}

static int apply_site2(pid_t pid, uint64_t addr, uint32_t disk_orig) {
    /* Restore b.ls first so validate() stays guarded, then write the guarded comparison */
    if (poke_u32(pid, addr, disk_orig) != 0) return -1;
    if (poke_u32(pid, addr - 28, VAL_MOV50_PATCH) != 0) return -2;
    if (poke_u32(pid, addr - 16, VAL_PREV4_PATCH) != 0) return -3;
    if (poke_u32(pid, addr - 12, VAL_PREV3_PATCH) != 0) return -4;
    if (poke_u32(pid, addr - 8, VAL_PREV2_PATCH) != 0) return -5;
    if (poke_u32(pid, addr - 4, VAL_PREV1_PATCH) != 0) return -6;
    return 0;
}

static int revert_site2(pid_t pid, uint64_t addr, uint32_t disk_orig) {
    if (poke_u32(pid, addr - 28, VAL_MOV100_ORIG) != 0) return -1;
    if (poke_u32(pid, addr - 16, VAL_PREV4_ORIG) != 0) return -2;
    if (poke_u32(pid, addr - 12, VAL_PREV3_ORIG) != 0) return -3;
    if (poke_u32(pid, addr - 8, VAL_PREV2_ORIG) != 0) return -4;
    if (poke_u32(pid, addr - 4, VAL_PREV1_ORIG) != 0) return -5;
    if (poke_u32(pid, addr, disk_orig) != 0) return -6;
    return 0;
}

static int apply_site4(pid_t pid, uint64_t addr) {
    if (poke_u32(pid, addr, MIN4_PATCH0) != 0) return -1;
    if (poke_u32(pid, addr + 4, MIN4_PATCH1) != 0) return -2;
    if (poke_u32(pid, addr + 8, MIN4_PATCH2) != 0) return -3;
    if (poke_u32(pid, addr + 12, MIN4_PATCH3) != 0) return -4;
    if (poke_u32(pid, addr + 16, MIN4_PATCH4) != 0) return -5;
    return 0;
}

static int revert_site4(pid_t pid, uint64_t addr, uint32_t disk_bne) {
    if (poke_u32(pid, addr, disk_bne) != 0) return -1;
    if (poke_u32(pid, addr + 4, MIN4_ORIG1) != 0) return -2;
    if (poke_u32(pid, addr + 8, MIN4_ORIG2) != 0) return -3;
    if (poke_u32(pid, addr + 12, MIN4_ORIG3) != 0) return -4;
    if (poke_u32(pid, addr + 16, MIN4_ORIG4) != 0) return -5;
    return 0;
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

    uint64_t off_ord = DEF_OFF_ORDINAL;
    uint64_t off_val = DEF_OFF_VALIDATE;
    uint64_t off_hist = DEF_OFF_HISTORY;
    uint64_t off_min4 = DEF_OFF_MIN4;
    uint32_t val_orig = 0, min4_orig = 0;
    int used_scan = 0;

    if (read_disk_u32(off_val, &val_orig) != 0 || (val_orig & VAL_BLS_MASK) != VAL_BLS_VAL ||
        read_disk_u32(off_min4, &min4_orig) != 0 || (min4_orig & MIN4_BNE_MASK) != MIN4_BNE_VAL) {
        if (scan_disk_for_sites(ex_off, ex_end - ex_start,
                                &off_ord, &off_val, &off_hist, &off_min4,
                                &val_orig, &min4_orig) != 0) {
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
    uint64_t addr_min4 = base + off_min4;

    uint32_t cur_ord = 0, cur_val = 0, cur_h0 = 0, cur_h2 = 0, cur_m0 = 0;
    int st_ord = check_ordinal_ctx(pid, addr_ord, &cur_ord);
    int st_val = check_validate_ctx(pid, addr_val, val_orig, &cur_val);
    int st_hist = check_history_ctx(pid, addr_hist, &cur_h0, &cur_h2);
    int st_min4 = check_min4_ctx(pid, addr_min4, min4_orig, &cur_m0);

    if ((st_ord < 0 || st_val < 0 || st_hist < 0 || st_min4 < 0) && !used_scan) {
        if (scan_disk_for_sites(ex_off, ex_end - ex_start,
                                &off_ord, &off_val, &off_hist, &off_min4,
                                &val_orig, &min4_orig) == 0) {
            addr_ord = base + off_ord;
            addr_val = base + off_val;
            addr_hist = base + off_hist;
            addr_min4 = base + off_min4;
            st_ord = check_ordinal_ctx(pid, addr_ord, &cur_ord);
            st_val = check_validate_ctx(pid, addr_val, val_orig, &cur_val);
            st_hist = check_history_ctx(pid, addr_hist, &cur_h0, &cur_h2);
            st_min4 = check_min4_ctx(pid, addr_min4, min4_orig, &cur_m0);
            used_scan = 1;
        }
    }

    int rc = 0;
    if (st_ord < 0 || st_val < 0 || st_hist < 0 || st_min4 < 0) {
        fprintf(stderr, "ERR: signature mismatch (unsupported build): ord=%d(0x%08x) val=%d(0x%08x) hist=%d(0x%08x/0x%08x) min4=%d(0x%08x)\n",
                st_ord, cur_ord, st_val, cur_val, st_hist, cur_h0, cur_h2, st_min4, cur_m0);
        rc = 3;
    } else if (mode == 0) {
        const char *state = (st_ord == 1 && st_val == 1 && st_hist == 1 && st_min4 == 1) ? "PATCHED"
                          : (st_ord == 0 && st_val == 0 && st_hist == 0 && st_min4 == 0) ? "STOCK"
                          : "PARTIAL";
        printf("OK: %s pid=%d base=0x%llx ord=%s(0x%08x) val=%s(0x%08x) hist=%s(0x%08x/0x%08x) min4=%s(0x%08x) scan=%d\n",
               state, (int)pid, (unsigned long long)base,
               st_ord == 1 ? "PATCHED" : "STOCK", cur_ord,
               st_val == 1 ? "PATCHED" : (st_val == 0 ? "STOCK" : "PARTIAL"), cur_val,
               st_hist == 1 ? "PATCHED" : (st_hist == 0 ? "STOCK" : "PARTIAL"), cur_h0, cur_h2,
               st_min4 == 1 ? "PATCHED" : (st_min4 == 0 ? "STOCK" : "PARTIAL"), cur_m0,
               used_scan);
    } else if (mode == 1) {
        if (st_ord == 1 && st_val == 1 && st_hist == 1 && st_min4 == 1) {
            printf("OK: ALREADY_PATCHED pid=%d base=0x%llx\n", (int)pid, (unsigned long long)base);
        } else {
            int e1 = (st_ord != 1) ? poke_u32(pid, addr_ord, ORD_PATCH) : 0;
            int e2 = (st_val != 1) ? apply_site2(pid, addr_val, val_orig) : 0;
            int e3 = (cur_h0 != HIST_PATCH0) ? poke_u32(pid, addr_hist, HIST_PATCH0) : 0;
            int e4 = (cur_h2 != HIST_PATCH2) ? poke_u32(pid, addr_hist + 8, HIST_PATCH2) : 0;
            int e5 = (st_min4 != 1) ? apply_site4(pid, addr_min4) : 0;
            if (e1 == 0 && e2 == 0 && e3 == 0 && e4 == 0 && e5 == 0) {
                printf("OK: APPLIED pid=%d base=0x%llx off=0x%llx/0x%llx/0x%llx/0x%llx scan=%d\n",
                       (int)pid, (unsigned long long)base,
                       (unsigned long long)off_ord, (unsigned long long)off_val,
                       (unsigned long long)off_hist, (unsigned long long)off_min4, used_scan);
            } else {
                fprintf(stderr, "ERR: poke failed e1=%d e2=%d e3=%d e4=%d e5=%d errno=%s\n",
                        e1, e2, e3, e4, e5, strerror(errno));
                rc = 4;
            }
        }
    } else if (mode == 2) {
        if (st_ord == 0 && st_val == 0 && st_hist == 0 && st_min4 == 0) {
            printf("OK: ALREADY_STOCK pid=%d base=0x%llx\n", (int)pid, (unsigned long long)base);
        } else {
            int e1 = (st_ord != 0) ? poke_u32(pid, addr_ord, ORD_ORIG) : 0;
            int e2 = (st_val != 0) ? revert_site2(pid, addr_val, val_orig) : 0;
            int e3 = (cur_h0 != HIST_ORIG0) ? poke_u32(pid, addr_hist, HIST_ORIG0) : 0;
            int e4 = (cur_h2 != HIST_ORIG2) ? poke_u32(pid, addr_hist + 8, HIST_ORIG2) : 0;
            int e5 = (st_min4 != 0) ? revert_site4(pid, addr_min4, min4_orig) : 0;
            if (e1 == 0 && e2 == 0 && e3 == 0 && e4 == 0 && e5 == 0) {
                printf("OK: REVERTED pid=%d base=0x%llx\n", (int)pid, (unsigned long long)base);
            } else {
                fprintf(stderr, "ERR: revert failed e1=%d e2=%d e3=%d e4=%d e5=%d errno=%s\n",
                        e1, e2, e3, e4, e5, strerror(errno));
                rc = 4;
            }
        }
    }

    ptrace(PTRACE_DETACH, pid, NULL, NULL);
    return rc;
}
