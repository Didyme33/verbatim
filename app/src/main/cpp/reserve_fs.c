// Fichiers prêtés par Réserve : un moteur natif ouvre un chemin « virtuel » (/reserve/…), on lui
// rend une copie du descripteur reçu de Réserve. SELinux interdit de rouvrir le fichier d'une autre
// app par son chemin (même /proc/self/fd/N) ; le descripteur, lui, se lit et se projette en mémoire.
//
// Les appels du moteur à open/fopen/stat… passent par sa table d'imports (GOT) : on remplace ces
// entrées dans la bibliothèque visée seulement. Les autres chemins vont tels quels à la libc.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <link.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <android/log.h>
#include <dirent.h>

#define TAG "ReserveFs"
#define LOG(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define PREFIX "/reserve/"
#define MAX_FILES 4096

static struct { char *path; int fd; } files[MAX_FILES];
static int nfiles;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;

static int is_virtual(const char *p) { return p && strncmp(p, PREFIX, sizeof(PREFIX) - 1) == 0; }

static int lookup(const char *path) {
    int fd = -1;
    pthread_mutex_lock(&lock);
    for (int i = 0; i < nfiles; i++) if (strcmp(files[i].path, path) == 0) { fd = files[i].fd; break; }
    pthread_mutex_unlock(&lock);
    return fd;
}

/** Un dossier virtuel : préfixe d'au moins un fichier enregistré. */
static int is_dir(const char *path) {
    size_t n = strlen(path);
    int found = 0;
    pthread_mutex_lock(&lock);
    for (int i = 0; i < nfiles && !found; i++)
        if (strncmp(files[i].path, path, n) == 0 && (files[i].path[n] == '/' || path[n - 1] == '/')) found = 1;
    pthread_mutex_unlock(&lock);
    return found;
}

static JavaVM *vm;
static jclass fsClass;
static jmethodID openMethod;

JNIEXPORT jint JNI_OnLoad(JavaVM *v, void *reserved) {
    vm = v;
    JNIEnv *env;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass c = (*env)->FindClass(env, "com/didyme/reserve/client/ReserveFs");
    if (c) {
        fsClass = (*env)->NewGlobalRef(env, c);
        openMethod = (*env)->GetStaticMethodID(env, c, "open", "(Ljava/lang/String;)I");
    }
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    return JNI_VERSION_1_6;
}

/**
 * Descripteur NEUF demandé à Réserve (par Kotlin) : sa position de lecture est indépendante. Les
 * copies (dup) d'un même descripteur partagent leur position : deux fils qui liraient le même
 * fichier en parallèle se mélangeraient. -1 si l'appel est impossible.
 */
static int fresh(const char *path) {
    if (!vm || !openMethod) return -1;
    JNIEnv *env = NULL;
    int attached = 0;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) == JNI_EDETACHED) {
        if ((*vm)->AttachCurrentThread(vm, &env, NULL) != JNI_OK) return -1;
        attached = 1;
    }
    jstring s = (*env)->NewStringUTF(env, path);
    int fd = (*env)->CallStaticIntMethod(env, fsClass, openMethod, s);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); fd = -1; }
    (*env)->DeleteLocalRef(env, s);
    if (attached) (*vm)->DetachCurrentThread(vm);
    return fd;
}

/** Un descripteur pour le fichier prêté : neuf si possible, sinon une copie remise au début. */
static int reopen(const char *path) {
    int fd = lookup(path);
    if (fd < 0) { errno = ENOENT; return -1; }
    int f = fresh(path);
    if (f >= 0) return f;
    int d = fcntl(fd, F_DUPFD_CLOEXEC, 0);
    if (d >= 0) lseek(d, 0, SEEK_SET);
    return d;
}

static int h_open(const char *path, int flags, ...) {
    mode_t mode = 0;
    if (flags & O_CREAT) { va_list ap; va_start(ap, flags); mode = (mode_t) va_arg(ap, int); va_end(ap); }
    if (!is_virtual(path)) return open(path, flags, mode);
    if ((flags & O_ACCMODE) != O_RDONLY) { errno = EROFS; return -1; }
    return reopen(path);
}
static int h_open_2(const char *path, int flags) { return h_open(path, flags); }
static int h_openat(int dirfd, const char *path, int flags, ...) {
    mode_t mode = 0;
    if (flags & O_CREAT) { va_list ap; va_start(ap, flags); mode = (mode_t) va_arg(ap, int); va_end(ap); }
    if (!is_virtual(path)) return openat(dirfd, path, flags, mode);
    return h_open(path, flags);
}
static FILE *h_fopen(const char *path, const char *mode) {
    if (!is_virtual(path)) return fopen(path, mode);
    if (strchr(mode, 'w') || strchr(mode, 'a') || strchr(mode, '+')) { errno = EROFS; return NULL; }
    int d = reopen(path);
    return d < 0 ? NULL : fdopen(d, "r");
}
static int fake_dir(struct stat *st) {
    memset(st, 0, sizeof(*st));
    st->st_mode = S_IFDIR | 0555;
    st->st_nlink = 2;
    return 0;
}
static int h_stat(const char *path, struct stat *st) {
    if (!is_virtual(path)) return stat(path, st);
    int fd = lookup(path);
    if (fd >= 0) return fstat(fd, st);
    if (is_dir(path)) return fake_dir(st);
    errno = ENOENT; return -1;
}
static int h_lstat(const char *path, struct stat *st) { return is_virtual(path) ? h_stat(path, st) : lstat(path, st); }
static int h_access(const char *path, int mode) {
    if (!is_virtual(path)) return access(path, mode);
    if (lookup(path) < 0 && !is_dir(path)) { errno = ENOENT; return -1; }
    if (mode & W_OK) { errno = EROFS; return -1; }
    return 0;
}
static char *h_realpath(const char *path, char *out) {
    if (!is_virtual(path)) return realpath(path, out);
    if (lookup(path) < 0 && !is_dir(path)) { errno = ENOENT; return NULL; }
    if (!out) return strdup(path);
    strncpy(out, path, PATH_MAX - 1); out[PATH_MAX - 1] = 0;
    return out;
}

// Dossiers virtuels : la liste des enfants immédiats des fichiers enregistrés.
#define VDIR_MAGIC 0x52455356u
struct vdir { unsigned magic; int count, next; struct dirent ent; char **names; unsigned char *types; };

static DIR *h_opendir(const char *path) {
    if (!is_virtual(path)) return opendir(path);
    if (!is_dir(path)) { errno = ENOENT; return NULL; }
    struct vdir *d = calloc(1, sizeof(*d));
    d->magic = VDIR_MAGIC;
    size_t n = strlen(path);
    while (n > 1 && path[n - 1] == '/') n--;
    pthread_mutex_lock(&lock);
    d->names = calloc(nfiles, sizeof(char *));
    d->types = calloc(nfiles, 1);
    for (int i = 0; i < nfiles; i++) {
        const char *f = files[i].path;
        if (strncmp(f, path, n) != 0 || f[n] != '/') continue;
        const char *rest = f + n + 1;
        const char *slash = strchr(rest, '/');
        size_t len = slash ? (size_t) (slash - rest) : strlen(rest);
        int dup = 0;
        for (int k = 0; k < d->count && !dup; k++) dup = strlen(d->names[k]) == len && strncmp(d->names[k], rest, len) == 0;
        if (dup) continue;
        d->names[d->count] = strndup(rest, len);
        d->types[d->count] = slash ? DT_DIR : DT_REG;
        d->count++;
    }
    pthread_mutex_unlock(&lock);
    return (DIR *) d;
}
static int ours(DIR *d) { return d && ((struct vdir *) d)->magic == VDIR_MAGIC; }
static struct dirent *h_readdir(DIR *dir) {
    if (!ours(dir)) return readdir(dir);
    struct vdir *d = (struct vdir *) dir;
    if (d->next >= d->count) return NULL;
    memset(&d->ent, 0, sizeof(d->ent));
    strncpy(d->ent.d_name, d->names[d->next], sizeof(d->ent.d_name) - 1);
    d->ent.d_type = d->types[d->next];
    d->ent.d_ino = (ino_t) (d->next + 1);
    d->next++;
    return &d->ent;
}
static int h_closedir(DIR *dir) {
    if (!ours(dir)) return closedir(dir);
    struct vdir *d = (struct vdir *) dir;
    for (int k = 0; k < d->count; k++) free(d->names[k]);
    free(d->names); free(d->types); d->magic = 0; free(d);
    return 0;
}

static const struct { const char *name; void *fn; } hooks[] = {
    {"opendir", (void *) h_opendir}, {"readdir", (void *) h_readdir}, {"readdir64", (void *) h_readdir}, {"closedir", (void *) h_closedir},
    {"open", (void *) h_open}, {"open64", (void *) h_open}, {"__open_2", (void *) h_open_2},
    {"openat", (void *) h_openat}, {"openat64", (void *) h_openat},
    {"fopen", (void *) h_fopen}, {"fopen64", (void *) h_fopen},
    {"stat", (void *) h_stat}, {"stat64", (void *) h_stat}, {"lstat", (void *) h_lstat}, {"lstat64", (void *) h_lstat},
    {"access", (void *) h_access}, {"realpath", (void *) h_realpath},
};

struct target { const char *suffix; int patched; };

static void patch_relocs(ElfW(Addr) bias, const ElfW(Rela) *rel, size_t count, const ElfW(Sym) *symtab, const char *strtab, int *patched) {
    long page = sysconf(_SC_PAGESIZE);
    for (size_t i = 0; i < count; i++) {
        unsigned type = ELF64_R_TYPE(rel[i].r_info);
#if defined(__aarch64__)
        if (type != R_AARCH64_JUMP_SLOT && type != R_AARCH64_GLOB_DAT) continue;
#elif defined(__x86_64__)
        if (type != R_X86_64_JUMP_SLOT && type != R_X86_64_GLOB_DAT) continue;
#endif
        const char *name = strtab + symtab[ELF64_R_SYM(rel[i].r_info)].st_name;
        for (size_t h = 0; h < sizeof(hooks) / sizeof(hooks[0]); h++) {
            if (strcmp(name, hooks[h].name) != 0) continue;
            void **slot = (void **) (bias + rel[i].r_offset);
            void *start = (void *) ((uintptr_t) slot & ~(uintptr_t) (page - 1));
            if (mprotect(start, page, PROT_READ | PROT_WRITE) != 0) { LOG("mprotect %s : %s", name, strerror(errno)); break; }
            *slot = hooks[h].fn;
            mprotect(start, page, PROT_READ);
            __builtin___clear_cache((char *) slot, (char *) (slot + 1));
            (*patched)++;
            break;
        }
    }
}

static int on_lib(struct dl_phdr_info *info, size_t size, void *data) {
    struct target *t = data;
    const char *name = info->dlpi_name;
    if (!name) return 0;
    size_t n = strlen(name), s = strlen(t->suffix);
    if (n < s || strcmp(name + n - s, t->suffix) != 0) return 0;
    const ElfW(Dyn) *dyn = NULL;
    for (int i = 0; i < info->dlpi_phnum; i++)
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) dyn = (const ElfW(Dyn) *) (info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
    if (!dyn) return 0;
    ElfW(Addr) bias = info->dlpi_addr;
    const ElfW(Sym) *symtab = NULL; const char *strtab = NULL;
    const ElfW(Rela) *jmprel = NULL, *rela = NULL; size_t jmpsz = 0, relasz = 0;
    for (; dyn->d_tag != DT_NULL; dyn++) {
        switch (dyn->d_tag) {
            case DT_SYMTAB: symtab = (const ElfW(Sym) *) (bias + dyn->d_un.d_ptr); break;
            case DT_STRTAB: strtab = (const char *) (bias + dyn->d_un.d_ptr); break;
            case DT_JMPREL: jmprel = (const ElfW(Rela) *) (bias + dyn->d_un.d_ptr); break;
            case DT_PLTRELSZ: jmpsz = dyn->d_un.d_val; break;
            case DT_RELA: rela = (const ElfW(Rela) *) (bias + dyn->d_un.d_ptr); break;
            case DT_RELASZ: relasz = dyn->d_un.d_val; break;
        }
    }
    if (!symtab || !strtab) return 0;
    if (jmprel) patch_relocs(bias, jmprel, jmpsz / sizeof(ElfW(Rela)), symtab, strtab, &t->patched);
    if (rela) patch_relocs(bias, rela, relasz / sizeof(ElfW(Rela)), symtab, strtab, &t->patched);
    return 1;
}

JNIEXPORT jint JNICALL Java_com_didyme_reserve_client_ReserveFs_hook(JNIEnv *env, jclass c, jstring lib) {
    const char *l = (*env)->GetStringUTFChars(env, lib, NULL);
    struct target t = {l, 0};
    dl_iterate_phdr(on_lib, &t);
    LOG("%s : %d imports remplacés", l, t.patched);
    (*env)->ReleaseStringUTFChars(env, lib, l);
    return t.patched;
}

JNIEXPORT jboolean JNICALL Java_com_didyme_reserve_client_ReserveFs_add(JNIEnv *env, jclass c, jstring path, jint fd) {
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    int copy = fcntl(fd, F_DUPFD_CLOEXEC, 0);
    jboolean ok = JNI_FALSE;
    pthread_mutex_lock(&lock);
    // Un modèle emprunté à nouveau : le nouveau descripteur remplace l'ancien.
    for (int i = 0; i < nfiles; i++) if (strcmp(files[i].path, p) == 0) {
        close(files[i].fd); files[i].fd = copy; ok = JNI_TRUE; break;
    }
    if (!ok && nfiles < MAX_FILES && copy >= 0) {
        files[nfiles].path = strdup(p); files[nfiles].fd = copy; nfiles++; ok = JNI_TRUE;
    }
    pthread_mutex_unlock(&lock);
    if (!ok && copy >= 0) close(copy);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return ok;
}
