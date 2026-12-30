#include <jni.h>
#include <android/log.h>
#include <dlfcn.h>
#include <elf.h>
#include <link.h>
#include <stdint.h>
#include <string.h>
#include <string>
#include <sys/mman.h>
#include <unistd.h>

#include <adrenotools/driver.h>

#define LOG_TAG "UntilThenVkHook"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static void *g_custom_vk_handle = nullptr;
static void *(*g_real_dlopen)(const char *, int) = nullptr;

static std::string ensure_trailing_slash(const char *path) {
    if (!path || !path[0]) return "";
    std::string out(path);
    if (out.back() != '/') out.push_back('/');
    return out;
}

static bool is_vulkan_lib_name(const char *filename) {
    if (!filename) return false;
    if (strcmp(filename, "libvulkan.so") == 0 || strcmp(filename, "libvulkan.so.1") == 0) {
        return true;
    }
    const char *slash = strrchr(filename, '/');
    if (slash) {
        const char *base = slash + 1;
        if (strcmp(base, "libvulkan.so") == 0 || strcmp(base, "libvulkan.so.1") == 0) {
            return true;
        }
    }
    return false;
}

static void *hooked_dlopen(const char *filename, int flags) {
    if (g_custom_vk_handle && is_vulkan_lib_name(filename)) {
        LOGI("Redirecting dlopen(%s) -> custom Vulkan handle %p", filename, g_custom_vk_handle);
        return g_custom_vk_handle;
    }
    return g_real_dlopen ? g_real_dlopen(filename, flags) : dlopen(filename, flags);
}

struct GotHookCtx {
    const char *target_so;
    const char *sym_name;
    void *replacement;
    void **original_out;
    bool hooked;
};

static int phdr_callback(struct dl_phdr_info *info, size_t /*size*/, void *data) {
    GotHookCtx *ctx = reinterpret_cast<GotHookCtx *>(data);
    if (!info->dlpi_name || !strstr(info->dlpi_name, ctx->target_so)) {
        return 0;
    }

    uintptr_t base = static_cast<uintptr_t>(info->dlpi_addr);
    const Elf64_Dyn *dyn = nullptr;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dyn = reinterpret_cast<const Elf64_Dyn *>(base + info->dlpi_phdr[i].p_vaddr);
            break;
        }
    }
    if (!dyn) return 0;

    const Elf64_Rela *jmprel = nullptr;
    size_t pltrelsz = 0;
    const Elf64_Sym *symtab = nullptr;
    const char *strtab = nullptr;

    for (const Elf64_Dyn *d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_JMPREL:
                jmprel = reinterpret_cast<const Elf64_Rela *>(base + d->d_un.d_ptr);
                break;
            case DT_PLTRELSZ:
                pltrelsz = static_cast<size_t>(d->d_un.d_val);
                break;
            case DT_SYMTAB:
                symtab = reinterpret_cast<const Elf64_Sym *>(base + d->d_un.d_ptr);
                break;
            case DT_STRTAB:
                strtab = reinterpret_cast<const char *>(base + d->d_un.d_ptr);
                break;
            default:
                break;
        }
    }

    if (!jmprel || !pltrelsz || !symtab || !strtab) {
        LOGW("Missing dynamic tables in %s", info->dlpi_name);
        return 0;
    }

    size_t count = pltrelsz / sizeof(Elf64_Rela);
    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) page_size = 4096;

    for (size_t i = 0; i < count; i++) {
        uint32_t rtype = ELF64_R_TYPE(jmprel[i].r_info);
        if (rtype != R_AARCH64_JUMP_SLOT) continue;
        uint32_t sym_idx = ELF64_R_SYM(jmprel[i].r_info);
        const char *name = strtab + symtab[sym_idx].st_name;
        if (strcmp(name, ctx->sym_name) != 0) continue;

        void **got_slot = reinterpret_cast<void **>(base + jmprel[i].r_offset);
        uintptr_t page_start = reinterpret_cast<uintptr_t>(got_slot) & ~(static_cast<uintptr_t>(page_size) - 1);
        if (mprotect(reinterpret_cast<void *>(page_start), static_cast<size_t>(page_size), PROT_READ | PROT_WRITE) != 0) {
            LOGE("mprotect RW failed on GOT slot for %s", name);
            return 0;
        }
        if (ctx->original_out && !*ctx->original_out) {
            *ctx->original_out = *got_slot;
        }
        *got_slot = ctx->replacement;
        __builtin___clear_cache(reinterpret_cast<char *>(got_slot), reinterpret_cast<char *>(got_slot + 1));
        mprotect(reinterpret_cast<void *>(page_start), static_cast<size_t>(page_size), PROT_READ);
        LOGI("Hooked %s in %s GOT at %p", name, info->dlpi_name, got_slot);
        ctx->hooked = true;
        return 1;
    }
    return 0;
}

static bool hook_godot_dlopen() {
    GotHookCtx ctx{};
    ctx.target_so = "libgodot_android.so";
    ctx.sym_name = "dlopen";
    ctx.replacement = reinterpret_cast<void *>(&hooked_dlopen);
    ctx.original_out = reinterpret_cast<void **>(&g_real_dlopen);
    ctx.hooked = false;
    dl_iterate_phdr(phdr_callback, &ctx);
    return ctx.hooked;
}

extern "C" JNIEXPORT void JNICALL
Java_com_polychroma_untilthen_DriverManager_nativeSetTurbo(JNIEnv *, jclass, jboolean turbo) {
    adrenotools_set_turbo(turbo == JNI_TRUE);
    LOGI("adrenotools_set_turbo(%d)", turbo == JNI_TRUE ? 1 : 0);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_polychroma_untilthen_DriverManager_nativeInstallVulkanDriver(
    JNIEnv *env,
    jclass,
    jstring jHookLibDir,
    jstring jDriverDir,
    jstring jDriverName,
    jstring jTmpLibDir,
    jboolean jTurbo
) {
    if (jTurbo == JNI_TRUE) {
        adrenotools_set_turbo(true);
    }

    if (!jHookLibDir || !jDriverDir || !jDriverName) {
        return env->NewStringUTF("ERROR: Missing driver parameters");
    }

    const char *rawHookLibDir = env->GetStringUTFChars(jHookLibDir, nullptr);
    const char *rawDriverDir = env->GetStringUTFChars(jDriverDir, nullptr);
    const char *rawDriverName = env->GetStringUTFChars(jDriverName, nullptr);
    const char *rawTmpLibDir = jTmpLibDir ? env->GetStringUTFChars(jTmpLibDir, nullptr) : nullptr;

    std::string hookLibDir = ensure_trailing_slash(rawHookLibDir);
    std::string driverDir = ensure_trailing_slash(rawDriverDir);
    std::string driverName(rawDriverName ? rawDriverName : "");
    std::string tmpLibDir = ensure_trailing_slash(rawTmpLibDir);

    env->ReleaseStringUTFChars(jHookLibDir, rawHookLibDir);
    env->ReleaseStringUTFChars(jDriverDir, rawDriverDir);
    env->ReleaseStringUTFChars(jDriverName, rawDriverName);
    if (rawTmpLibDir) {
        env->ReleaseStringUTFChars(jTmpLibDir, rawTmpLibDir);
    }

    if (hookLibDir.empty() || driverDir.empty() || driverName.empty()) {
        return env->NewStringUTF("ERROR: Empty driver path or name");
    }

    LOGI("Opening custom Vulkan driver: dir=%s name=%s hookDir=%s",
         driverDir.c_str(), driverName.c_str(), hookLibDir.c_str());

    void *vk = adrenotools_open_libvulkan(
        RTLD_NOW | RTLD_LOCAL,
        ADRENOTOOLS_DRIVER_CUSTOM,
        tmpLibDir.empty() ? nullptr : tmpLibDir.c_str(),
        hookLibDir.c_str(),
        driverDir.c_str(),
        driverName.c_str(),
        nullptr,
        nullptr
    );

    if (!vk) {
        const char *err = dlerror();
        std::string msg = "ERROR: Driver load failed";
        if (err && err[0]) {
            msg += ": ";
            msg += err;
        }
        LOGE("%s", msg.c_str());
        return env->NewStringUTF(msg.c_str());
    }

    void *getProc = dlsym(vk, "vkGetInstanceProcAddr");
    void *createInst = dlsym(vk, "vkCreateInstance");
    if (!getProc || !createInst) {
        LOGE("Custom Vulkan handle missing core symbols (getProc=%p, createInst=%p)", getProc, createInst);
        return env->NewStringUTF("ERROR: Driver missing Vulkan entry points (fallback to system)");
    }

    g_custom_vk_handle = vk;

    if (!hook_godot_dlopen()) {
        LOGE("Failed to hook dlopen in libgodot_android.so");
        g_custom_vk_handle = nullptr;
        return env->NewStringUTF("ERROR: Could not hook libgodot_android.so (fallback to system)");
    }

    LOGI("Custom Vulkan driver hooked successfully (handle=%p)", vk);
    return env->NewStringUTF("OK");
}
