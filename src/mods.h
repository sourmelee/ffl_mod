/* Mod packs and feature switches (English edition).
 *
 * The manager app merges the chosen packs into one file, fflmod_mods.pak, in the game's own folder.
 * The format is described in docs/MOD_PACKS.md. The pak is only read here, once at start for its index and
 * then whenever the game asks for one of the files in it. Game files are never written.
 *
 * All of the game's assets come through MtxFileManager::LoadFile (graphics, data, text) and
 * MtxFileManager::OpenFileForResource (sound); both look the file up by name. We answer first when a pack
 * has that name. Names are compared without folder and extension: these are unique in the 1.2.0 main.obb. */

/* ---------- switches ---------- */
/* Bits of the "off" mask in the pak. Never renumber: the manager's Features.kt uses the same numbers. */
enum {
    SW_DASH = 0,        /* field dash and its button */
    SW_WIDE = 1,        /* widescreen and 4:3 */
    SW_JOBS = 2,        /* jobs and event skills of the other side */
    SW_JOBLESS = 3,     /* Jobless inherits from mastered jobs; Recollect costs 2 */
    SW_GUESTS = 4,      /* stronger guests, Styx, everyone in the formation list, benched slots */
    SW_SUMMONS = 5,     /* summons shared between the scenarios */
    SW_REWARDS = 6,     /* reward rates, recovery on level up, Tail Battle AUTO, Config tab */
    SW_COMBAT = 7,      /* counters against physical skills, stronger Slow, fusion learning */
    SW_ENEMIES = 8,     /* rebalanced monsters */
    SW_CHALLENGE = 9,   /* challenge dungeon moogles and easier rare items */
    SW_SHOPS = 10,      /* Alarm and Dream Harp in shops, the Fey merchant's chests */
    SW_WORLDS = 11,     /* the rift between the Worlds of Light, Darkness and Dusk */
    SW_COUNT = 12
};
static unsigned g_switchOff;
#define FEATURE(x) (!((g_switchOff >> (x)) & 1u))

/* ---------- the pak ---------- */
#define MODS_FILE  EXT_DIR "fflmod_mods.pak"
#define MODS_BOOT  EXT_DIR "fflmod_boot.txt"
#define MODS_MAX   4096
#define MODS_NAMES 65536
#define MODS_HEAD  28
typedef struct { unsigned name, off, size; } ModEntry;     /* as stored, little endian; sorted by name */
static ModEntry g_modIdx[MODS_MAX];
static char g_modNames[MODS_NAMES];
static int g_modCount;
static unsigned g_modServed;

typedef struct { u8 *p; int n; u8 flag; } ByteArr;          /* bytearray, returned in x0/x1 */
typedef ByteArr (*LoadFileFn)(void *fm, const char *name);
typedef void *(*OpenResFn)(void *fm, const char *name, int stream, int limit);
typedef int (*FileExistFn)(void *fm, const char *name);
typedef int (*TexBufFn)(void *tex, ByteArr *ba);
typedef void (*NewByteFn)(ByteArr *ba, int n);
typedef void (*ReaderCtorFn)(void *reader);
typedef void *(*AllocFn)(unsigned long n);
typedef void (*ReleaseFn)(void *p);
static LoadFileFn g_origLoadFile;
static OpenResFn g_origOpenRes;
static FileExistFn g_origFileExist;
static TexBufFn g_origTexBuf;
static NewByteFn p_NewByte;
static ReaderCtorFn p_ReaderCtor;
static AllocFn p_New, p_NewArr;                             /* operator new, new[] */
static ReleaseFn p_Delete, p_DeleteArr, p_FreeBytes;

static int read_all(int fd, void *buf, unsigned n)
{
    u8 *p = buf;
    while (n) {
        long r = read(fd, p, n);
        if (r <= 0) return 0;
        p += r; n -= (unsigned)r;
    }
    return 1;
}
static unsigned mods_fnv(unsigned h, const void *data, unsigned n)
{
    const u8 *p = data;
    for (unsigned i = 0; i < n; i++) h = (h ^ p[i]) * 0x01000193u;
    return h;
}

/* Compare the stem of a file name ("dir/mc0_0.dat" -> "mc0_0") with an index name. */
static int stem_cmp(const char *name, const char *stem)
{
    const char *s = name, *dot = 0;
    for (const char *q = name; *q; q++) if (*q == '/') s = q + 1;
    for (const char *q = s; *q; q++) if (*q == '.') dot = q;
    for (;; s++, stem++) {
        u8 a = (dot && s >= dot) ? 0 : (u8)*s, b = (u8)*stem;
        if (a != b) return a < b ? -1 : 1;
        if (!a) return 0;
    }
}
static const ModEntry *mod_find(const char *name)
{
    int lo = 0, hi = g_modCount;
    if (!name) return 0;
    while (lo < hi) {
        int mid = (lo + hi) / 2, c = stem_cmp(name, g_modNames + g_modIdx[mid].name);
        if (!c) return &g_modIdx[mid];
        if (c < 0) hi = mid; else lo = mid + 1;
    }
    return 0;
}
/* Every request opens the pak on its own, so the sound thread and the game thread cannot disturb each other. */
static int mod_read(const ModEntry *e, void *buf)
{
    int fd = open(MODS_FILE, 0);
    if (fd < 0) return 0;
    int ok = lseek(fd, (long)e->off, 0) == (long)e->off && read_all(fd, buf, e->size);
    close(fd);
    return ok;
}
static void mod_note(const char *name, const ModEntry *e, int ok)
{
    if (!ok) LOGE("mods: %s: cannot read, using the game's file", name);
    else if (g_modServed++ < 200) LOGI("mods: %s (%u bytes)", name, e->size);
}

static ByteArr hook_LoadFile(void *fm, const char *name)
{
    const ModEntry *e = mod_find(name);
    if (e) {
        ByteArr ba = { 0, 0, 0 };
        p_NewByte(&ba, (int)e->size);
        int ok = ba.p && mod_read(e, ba.p);
        mod_note(name, e, ok);
        if (ok) return ba;
        if (ba.p) p_FreeBytes(ba.p);
    }
    return g_origLoadFile(fm, name);
}

/* MtxFileReader (0x38 bytes) over memory, in the state its own Open leaves it in:
   +8 start, +0xc position, +0x10 length, +0x20 FILE*, +0x28 data (new[]), +0x30 length, +0x34 XOR key */
static void *hook_OpenRes(void *fm, const char *name, int stream, int limit)
{
    const ModEntry *e = mod_find(name);
    if (e) {
        u8 *buf = p_NewArr(e->size), *r = buf ? p_New(0x38) : 0;
        int ok = r && mod_read(e, buf);
        mod_note(name, e, ok);
        if (ok) {
            p_ReaderCtor(r);
            RD(int, r, 0x10) = (int)e->size;
            RD(u8 *, r, 0x28) = buf;
            RD(int, r, 0x30) = (int)e->size;
            return r;
        }
        if (r) p_Delete(r);
        if (buf) p_DeleteArr(buf);
    }
    return g_origOpenRes(fm, name, stream, limit);
}
static int hook_FileExist(void *fm, const char *name)
{
    return mod_find(name) ? 1 : g_origFileExist(fm, name) & 1;
}

/* Most of the game's textures are drawn smaller than they are stored (a 68x76 monster in a 128x128 texture).
   ICP files say so in their header. The "INP" form, an ordinary PNG after 4 bytes, cannot, so the manager puts
   the drawn size behind the PNG and marks the file "INM"; the game does not look at that third letter. */
static int hook_TexBuf(void *tex, ByteArr *ba)
{
    int w = 0, h = 0;
    if (ba && ba->p && ba->n > 20) {
        const u8 *p = ba->p, *t = p + ba->n - 8;
        if (p[0] == 'I' && p[1] == 'N' && p[2] == 'M' && t[0] == 'F' && t[1] == 'L' && t[2] == 'G' && t[3] == 'S') {
            w = t[4] | t[5] << 8;
            h = t[6] | t[7] << 8;
        }
    }
    int r = g_origTexBuf(tex, ba);
    if ((r & 1) && w > 0 && h > 0 && w <= RD(int, tex, 0x40) && h <= RD(int, tex, 0x44)) {
        RD(int, tex, 0x38) = w;
        RD(int, tex, 0x3c) = h;
    }
    return r;
}

/* Read the index. Anything unexpected leaves the game as it is: no packs, every feature on. */
static int mods_load(void)
{
    u8 h[MODS_HEAD];
    g_switchOff = 0; g_modCount = 0;
    int fd = open(MODS_FILE, 0);
    if (fd < 0) return 0;
    const char *bad = 0;
    long size = lseek(fd, 0, 2);
    lseek(fd, 0, 0);
    if (size < MODS_HEAD || !read_all(fd, h, MODS_HEAD) || h[0] != 'F' || h[1] != 'F' || h[2] != 'L' || h[3] != 'P') bad = "not a pak";
    else if (RD(unsigned, h, 4) != 1) bad = "unknown version";
    else if (RD(unsigned, h, 20) != (unsigned long)size) bad = "wrong size";
    unsigned n = RD(unsigned, h, 12), nb = RD(unsigned, h, 16);
    if (!bad && (n > MODS_MAX || nb > MODS_NAMES || (n && !nb))) bad = "index too large";
    if (!bad && (!read_all(fd, g_modIdx, n * sizeof(ModEntry)) || !read_all(fd, g_modNames, nb))) bad = "index cut short";
    close(fd);
    if (!bad && mods_fnv(mods_fnv(mods_fnv(0x811c9dc5u, h + 8, 16), g_modIdx, n * sizeof(ModEntry)), g_modNames, nb) != RD(unsigned, h, 24)) bad = "damaged index";
    if (!bad && nb && g_modNames[nb - 1]) bad = "open name";
    for (unsigned i = 0; !bad && i < n; i++) {
        const ModEntry *e = &g_modIdx[i];
        if (e->name >= nb || !e->size || e->size > 0x7fffffffu || e->off > (unsigned long)size || e->size > (unsigned long)size - e->off) bad = "bad entry";
        else if (i && !(stem_cmp(g_modNames + g_modIdx[i - 1].name, g_modNames + e->name) < 0)) bad = "not sorted";
    }
    if (bad) { LOGE("mods: %s, ignored", bad); return -1; }
    g_switchOff = RD(unsigned, h, 8) & ((1u << SW_COUNT) - 1);
    g_modCount = (int)n;
    LOGI("mods: %u file(s), features off %x", n, g_switchOff);
    return 1;
}

/* A pack that stops the game from starting would do so every time. Count starts that did not live for
   MODS_ALIVE frames; after three in a row leave the packs out until the manager applies new settings
   (which removes the count). The switches stay as chosen. */
#define MODS_ALIVE 450
static int g_bootPending;
static void boot_write(int n)
{
    int fd = open(MODS_BOOT, 0x241 /* O_WRONLY|O_CREAT|O_TRUNC */, 0660);
    char c[2] = { (char)('0' + n), '\n' };
    if (fd < 0) return;
    if (write(fd, c, 2) != 2) LOGE("mods: cannot write the start count");
    close(fd);
}
static void mods_boot(void)
{
    if (!g_modCount) return;
    char c = '0';
    int fd = open(MODS_BOOT, 0);
    if (fd >= 0) { if (read(fd, &c, 1) != 1) c = '0'; close(fd); }
    int n = c >= '0' && c <= '9' ? c - '0' : 0;
    if (n >= 3) { LOGE("mods: the last %d starts failed, packs left out", n); g_modCount = 0; return; }
    boot_write(n + 1);
    g_bootPending = 1;
}
static void mods_alive(unsigned frame)
{
    if (g_bootPending && frame >= MODS_ALIVE) { g_bootPending = 0; boot_write(0); }
}

/* Called before any other hook, so that FEATURE() is right from the start. */
static void mods_init(void) { mods_load(); mods_boot(); }

/* ---- new maps (manager: core/Content.java) ----
   The maps themselves are files like any other: the chapter's index names one more mpk file. Only two things need
   help here: their names, and saves that were made on a map whose pack is gone. */
#define MODS_NEW_MAP  3200              /* no chapter of the game has a map from here on, but for 7777 and 9900 up */
#define MODS_NAME_ID  20000             /* GetMapName number of a new map: this + map */
static char g_mapNames[32768];          /* {u16 number, big endian; UTF-8 text; 0} ... */
static int g_mapNamesLen;
static void mods_read_names(void)
{
    const ModEntry *e = mod_find("fflmod_names");
    g_mapNamesLen = e && e->size <= sizeof(g_mapNames) && mod_read(e, g_mapNames) && !g_mapNames[e->size - 1] ? (int)e->size : 0;
}
static const char *mods_map_name(int id)
{
    if (id < MODS_NAME_ID) return 0;
    for (int i = 0; i + 2 < g_mapNamesLen; ) {
        int n = (u8)g_mapNames[i] << 8 | (u8)g_mapNames[i + 1];
        if (n == id) return g_mapNames + i + 2;
        for (i += 2; g_mapNames[i]; ) i++;
        i++;
    }
    return 0;
}
/* LoadMap found no such map. Where to go instead: the chapter's world map (1), or its first map. -1: this is not ours. */
static int mods_other_map(void *game, int map)
{
    if (!game || map < MODS_NEW_MAP) return -1;
    int packs = RD(int, game, 0x7bff4), other = -1;
    if (!RDP(game, 0x7bff8) || !RDP(game, 0x7c000)) return -1;
    for (int k = 0; k < packs; k++) {
        int n = RD(int, RDP(game, 0x7bff8), 4 * k);
        u8 *list = RDP(RDP(game, 0x7c000), 8 * k);
        for (int i = 0; list && i < n; i++) {
            u8 *info = RDP(list, 8 * i);            /* {file, map, size, offset} */
            int id = info ? RD(int, info, 4) : -1;
            if (id == map) return -1;               /* it is there, so something else went wrong */
            if (id == 1 || (id > 0 && other < 0)) other = id;
        }
    }
    LOGE("mods: map %d is gone, going to map %d", map, other);
    return other;
}

static void mods_install(void *h)
{
    if (!g_modCount) return;
    p_NewByte = (NewByteFn)dlsym(h, "_ZN9bytearray8new_byteEi");
    p_ReaderCtor = (ReaderCtorFn)dlsym(h, "_ZN13MtxFileReaderC1Ev");
    p_New = (AllocFn)dlsym(h, "_Znwm");
    p_NewArr = (AllocFn)dlsym(h, "_Znam");
    p_Delete = (ReleaseFn)dlsym(h, "_ZdlPv");
    p_DeleteArr = (ReleaseFn)dlsym(h, "_ZdaPv");
    p_FreeBytes = (ReleaseFn)dlsym(h, "_Z5_FREEPv");
    if (!p_NewByte || !p_ReaderCtor || !p_New || !p_NewArr || !p_Delete || !p_DeleteArr || !p_FreeBytes) {
        LOGE("mods: missing parts, packs left out");
        g_modCount = 0;
        return;
    }
    int a = english_import(h, "_ZN14MtxFileManager8LoadFileEPKc", (uintptr_t)hook_LoadFile, (void **)&g_origLoadFile);
    int b = english_import(h, "_ZN14MtxFileManager19OpenFileForResourceEPKcbi", (uintptr_t)hook_OpenRes, (void **)&g_origOpenRes);
    int c = english_import(h, "_ZN14MtxFileManager11IsFileExistEPKc", (uintptr_t)hook_FileExist, (void **)&g_origFileExist);
    int d = english_import(h, "_ZN10MtxTexture24LoadTextureFromICPBufferER9bytearray", (uintptr_t)hook_TexBuf, (void **)&g_origTexBuf);
    mods_read_names();
    LOGI("mods: hooks file %d sound %d exist %d texture %d", a, b, c, d);
}
