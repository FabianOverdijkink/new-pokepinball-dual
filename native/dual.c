/*
 * What of the game goes where on the RG DDS's two screens (a change to "New
 * Poke Pinball Ruby and Sapphire" by Zallax and contributors,
 * https://github.com/ZallaxDev/new-pokepinball, CC BY-NC-SA 4.0).
 *
 * The game's library is left as it was. A few of the calls it makes between
 * its own parts pass through here (their entries in its call table), and get
 * another size to draw at:
 * - a table is drawn over both screens, with what comes over it (the pause,
 *   the shop, a catch, the scores) on the upper one alone;
 * - all else (the intro, the menus, the options) has the upper screen.
 * Each picture says which it is by its time (PinballDualview.Splitter).
 * If any of these calls is not there, in a later version, none is changed.
 */
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <android/log.h>
#include <dlfcn.h>
#include <elf.h>
#include <jni.h>
#include <link.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "Dualview", __VA_ARGS__)

static int sWide, sHigh, sTop;   /* a table's picture, and its part on the upper screen */
static int sMenuWide, sMenuHigh; /* all else */

static const void *sBoard, *sTable, *sClassic, *sTarget;
static bool sSpread, sPart, sAddon;
static int64_t sCount;

/* The game's functions called through here: X(result, name, parameters). */
#define CALLS \
    X(void, SDL_GL_GetDrawableSize, (void *window, int *w, int *h)) \
    X(void, SDL_GL_SwapWindow, (void *window)) \
    X(void, NxVideo_SetBoardFrame, (const void *frame, const void *table)) \
    X(void, NxVideo_SetClassicFrame, (const void *frame)) \
    X(void, NxGfx_SetTarget, (void *colour, void *depth)) \
    X(void, NxGfx_Scissor, (bool on, int x, int y, int w, int h)) \
    X(void, FeBoard_Draw, (void *out, int w, int h, const void *state)) \
    X(void, FeOptions_DrawOverlay, (void *out, int w, int h)) \
    X(bool, FeOptions_Covers, (int w, int h, float part[4])) \
    X(bool, FeAddon_Draw, (void *out, int w, int h)) \
    X(void, FeAddon_DrawOver, (void *out, int w, int h)) \
    X(void, FeNews_Draw, (void *out, int w, int h)) \
    X(void, NxTable_PrepareStep, (int field, int w, int h)) \
    X(void, NxTouch_CornerSize, (float *w, float *h))
/* And those only asked. */
#define ASKS \
    X(void, NxGfx_Viewport, (int x, int y, int w, int h)) \
    X(void *, NxGfx_ScreenTexture, (void)) \
    X(bool, FeLanguage_Active, (void)) \
    X(bool, FeRom_Active, (void)) \
    X(bool, FeModels_Active, (void)) \
    X(bool, FeUnlock_Active, (void)) \
    X(bool, FeBoard_TakesTouch, (void)) \
    X(bool, FeOptions_IsOpen, (void))

#define X(result, name, parameters) static result (*r_##name) parameters;
CALLS
ASKS
#undef X

/* ---- the size of each picture ---- */

static void h_SDL_GL_GetDrawableSize(void *window, int *w, int *h)
{
    (void)window;
    sSpread = (sClassic != NULL || (sBoard != NULL && sTable != NULL)) && !sAddon && !r_FeLanguage_Active()
              && !r_FeRom_Active() && !r_FeModels_Active() && !r_FeUnlock_Active();
    *w = sSpread ? sWide : sMenuWide;
    *h = sSpread ? sHigh : sMenuHigh;
}

static void h_SDL_GL_SwapWindow(void *window)
{
    static PFNEGLPRESENTATIONTIMEANDROIDPROC time;
    bool dark = sSpread && (r_FeBoard_TakesTouch() || r_FeOptions_IsOpen());

    if (time == NULL)
        time = (PFNEGLPRESENTATIONTIMEANDROIDPROC)eglGetProcAddress("eglPresentationTimeANDROID");
    if (time != NULL)
        time(eglGetCurrentDisplay(), eglGetCurrentSurface(EGL_DRAW), ++sCount * 16 + (sSpread ? 1 : 0) + (dark ? 2 : 0));
    r_SDL_GL_SwapWindow(window);
}

static void h_NxVideo_SetBoardFrame(const void *frame, const void *table)
{
    sBoard = frame, sTable = table;
    r_NxVideo_SetBoardFrame(frame, table);
}

static void h_NxVideo_SetClassicFrame(const void *frame)
{
    sClassic = frame;
    r_NxVideo_SetClassicFrame(frame);
}

static bool h_FeAddon_Draw(void *out, int w, int h)
{
    return sAddon = r_FeAddon_Draw(out, w, h);
}

/* The table of the field chosen in the menu is made at a table's size. */
static void h_NxTable_PrepareStep(int field, int w, int h)
{
    (void)w, (void)h;
    r_NxTable_PrepareStep(field, sWide, sHigh);
}

/* ---- over a table: the upper screen alone ---- */

static void h_NxGfx_SetTarget(void *colour, void *depth)
{
    r_NxGfx_SetTarget(colour, depth);
    sTarget = colour;
    if (sPart && colour != NULL && colour == r_NxGfx_ScreenTexture())
        r_NxGfx_Viewport(0, sHigh - sTop, sWide, sTop);
}

static void h_NxGfx_Scissor(bool on, int x, int y, int w, int h)
{
    if (sPart && on && sTarget != NULL && sTarget == r_NxGfx_ScreenTexture())
        y += sHigh - sTop;
    r_NxGfx_Scissor(on, x, y, w, h);
}

static bool Begin(const void *out)
{
    return sPart = sSpread && out == r_NxGfx_ScreenTexture();
}

static void End(void *out)
{
    if (!sPart)
        return;
    sPart = false;
    r_NxGfx_SetTarget(out, NULL); /* the whole picture again */
}

static void h_FeBoard_Draw(void *out, int w, int h, const void *state)
{
    r_FeBoard_Draw(out, w, Begin(out) ? sTop : h, state);
    End(out);
}

static void h_FeOptions_DrawOverlay(void *out, int w, int h)
{
    r_FeOptions_DrawOverlay(out, w, Begin(out) ? sTop : h);
    End(out);
}

static void h_FeAddon_DrawOver(void *out, int w, int h)
{
    r_FeAddon_DrawOver(out, w, Begin(out) ? sTop : h);
    End(out);
}

static void h_FeNews_Draw(void *out, int w, int h)
{
    r_FeNews_Draw(out, w, Begin(out) ? sTop : h);
    End(out);
}

/* The part of the table hidden by the options, which it then does not draw. */
static bool h_FeOptions_Covers(int w, int h, float part[4])
{
    bool covers = r_FeOptions_Covers(w, sSpread ? sTop : h, part);

    if (covers && sSpread)
        part[1] *= (float)sTop / sHigh, part[3] *= (float)sTop / sHigh;
    return covers;
}

/* The clock keeps under the table's counters, which are lower in a high picture. */
static void h_NxTouch_CornerSize(float *w, float *h)
{
    r_NxTouch_CornerSize(w, h);
    if (sPart && *h < (sHigh * .05f + sWide * .06f) / sTop)
        *h = (sHigh * .05f + sWide * .06f) / sTop;
}

/* ---- the game's call table ---- */

typedef struct
{
    const char *name;
    void *here;
    void **real;
    void **slot;
} Call;

static Call sCalls[] = {
#define X(result, name, parameters) {#name, (void *)h_##name, (void **)&r_##name, NULL},
    CALLS
#undef X
};
#define COUNT (sizeof(sCalls) / sizeof(sCalls[0]))

static int Look(struct dl_phdr_info *info, size_t size, void *found)
{
    const ElfW(Dyn) *d = NULL;
    const ElfW(Rela) *rela = NULL;
    const ElfW(Sym) *symbols = NULL;
    const char *names = NULL;
    size_t bytes = 0;

    (void)size;
    if (info->dlpi_name == NULL || strstr(info->dlpi_name, "libmain.so") == NULL)
        return 0;
    for (int i = 0; i < info->dlpi_phnum; i++)
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC)
            d = (const ElfW(Dyn) *)(info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
    for (; d != NULL && d->d_tag != DT_NULL; d++)
    {
        if (d->d_tag == DT_JMPREL)
            rela = (const ElfW(Rela) *)(info->dlpi_addr + d->d_un.d_ptr);
        else if (d->d_tag == DT_PLTRELSZ)
            bytes = d->d_un.d_val;
        else if (d->d_tag == DT_SYMTAB)
            symbols = (const ElfW(Sym) *)(info->dlpi_addr + d->d_un.d_ptr);
        else if (d->d_tag == DT_STRTAB)
            names = (const char *)(info->dlpi_addr + d->d_un.d_ptr);
    }
    if (rela == NULL || symbols == NULL || names == NULL)
        return 1;
    for (size_t i = 0; i < bytes / sizeof(*rela); i++)
    {
        const char *name = names + symbols[ELF64_R_SYM(rela[i].r_info)].st_name;

        for (size_t c = 0; c < COUNT; c++)
            if (strcmp(name, sCalls[c].name) == 0)
                sCalls[c].slot = (void **)(info->dlpi_addr + rela[i].r_offset), ++*(int *)found;
    }
    return 1;
}

static bool Put(void **slot, void *to)
{
    uintptr_t page = (uintptr_t)getpagesize(), at = (uintptr_t)slot & ~(page - 1);

    if (mprotect((void *)at, page, PROT_READ | PROT_WRITE) != 0)
        return false;
    *slot = to;
    mprotect((void *)at, page, PROT_READ);
    return true;
}

/* The sizes: a table's picture and its upper part, and the menus'. Called
 * before the game starts. False: nothing changed. */
JNIEXPORT jboolean JNICALL Java_dev_zallax_pinball_PinballDualview_layout(JNIEnv *env, jclass cls, jint wide, jint high,
                                                                          jint top, jint menuWide, jint menuHigh)
{
    void *game = dlopen("libmain.so", RTLD_NOW | RTLD_NOLOAD);
    int found = 0;

    (void)env, (void)cls;
    if (game == NULL)
    {
        LOG("the game's library is not there");
        return false;
    }
#define X(result, name, parameters) \
    if ((*(void **)&r_##name = dlsym(game, #name)) == NULL) \
    { \
        LOG("not in this version: " #name); \
        return false; \
    }
    ASKS
#undef X
    dl_iterate_phdr(Look, &found);
    for (size_t c = 0; c < COUNT; c++)
    {
        if (sCalls[c].slot == NULL)
        {
            LOG("not called in this version: %s", sCalls[c].name);
            return false;
        }
        *sCalls[c].real = *sCalls[c].slot;
    }
    sWide = wide, sHigh = high, sTop = top, sMenuWide = menuWide, sMenuHigh = menuHigh;
    for (size_t c = 0; c < COUNT; c++)
        if (!Put(sCalls[c].slot, sCalls[c].here))
        {
            while (c-- > 0)
                Put(sCalls[c].slot, *sCalls[c].real);
            LOG("the call table cannot be written");
            return false;
        }
    LOG("%d calls through here", found);
    return true;
}
