// JNI bridge to the official Cactus v4 runtime (cactus.h). The runtime holds global
// state, so the Kotlin side (CactusEngine) serializes every call behind one mutex.
#include <jni.h>
#include <android/log.h>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>
#include <cstring>
#include <string>
#include <vector>
#include "cactus.h"

#define TAG "BmaxCactus"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {

struct Mapping { void* addr = nullptr; size_t size = 0; };
// Weights stay mapped for the process lifetime: the runtime may keep pointers into them.
std::vector<Mapping> g_maps;

std::string str(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out(c);
    env->ReleaseStringUTFChars(s, c);
    return out;
}

const char* opt(const std::string& s) { return s.empty() ? nullptr : s.c_str(); }

jstring error(JNIEnv* env, const char* where) {
    const char* e = cactus_last_error();
    std::string msg = std::string("!ERR ") + where + ": " + (e && *e ? e : "unknown error");
    LOGE("%s", msg.c_str());
    return env->NewStringUTF(msg.c_str());
}

// Runs fn(buffer, capacity) and grows the buffer when the result does not fit.
template <typename F>
jstring withBuffer(JNIEnv* env, const char* where, F fn) {
    int cap = 64 * 1024;
    for (int attempt = 0; attempt < 4; ++attempt) {
        std::vector<char> buf(cap, 0);
        int n = fn(buf.data(), cap);
        if (n < 0) return error(env, where);
        // The runtime writes a NUL-terminated string; the return value is not a length.
        size_t len = strnlen(buf.data(), (size_t) cap);
        if (len < (size_t) cap - 1) return env->NewStringUTF(buf.data());
        cap *= 2;
    }
    return env->NewStringUTF("!ERR output too large");
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_app_bmax_engine_CactusNative_load(JNIEnv* env, jobject, jstring path) {
    std::string p = str(env, path);
    int fd = open(p.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) return env->NewStringUTF("!ERR cannot open model file");
    struct stat st {};
    if (fstat(fd, &st) != 0 || st.st_size <= 0) { close(fd); return env->NewStringUTF("!ERR empty model file"); }
    // Copy-on-write private mapping: pages load lazily and the file is never modified.
    void* addr = mmap(nullptr, (size_t) st.st_size, PROT_READ | PROT_WRITE, MAP_PRIVATE, fd, 0);
    close(fd);
    if (addr == MAP_FAILED) return env->NewStringUTF("!ERR cannot map model file");
    int rc = cactus_load(static_cast<const unsigned char*>(addr), (unsigned long long) st.st_size);
    if (rc < 0) { munmap(addr, (size_t) st.st_size); return error(env, "load"); }
    g_maps.push_back({addr, (size_t) st.st_size});
    return env->NewStringUTF("");
}

JNIEXPORT jint JNICALL
Java_app_bmax_engine_CactusNative_models(JNIEnv*, jobject) { return cactus_models(); }

JNIEXPORT jstring JNICALL
Java_app_bmax_engine_CactusNative_complete(JNIEnv* env, jobject, jstring system, jstring toolsJson,
                                           jstring input, jint maxTokens) {
    std::string sys = str(env, system), tools = str(env, toolsJson), in = str(env, input);
    if (cactus_init(opt(sys), opt(tools), nullptr) < 0) return error(env, "init");
    jstring out = withBuffer(env, "complete", [&](char* b, int c) {
        return cactus_complete(in.c_str(), nullptr, 0, maxTokens, b, c);
    });
    cactus_reset();
    return out;
}

JNIEXPORT jstring JNICALL
Java_app_bmax_engine_CactusNative_transcribe(JNIEnv* env, jobject, jfloatArray pcm, jstring language,
                                             jstring keywords, jboolean wordTimestamps) {
    std::string lang = str(env, language), kw = str(env, keywords);
    jsize n = env->GetArrayLength(pcm);
    std::vector<float> samples(n);
    env->GetFloatArrayRegion(pcm, 0, n, samples.data());
    return withBuffer(env, "transcribe", [&](char* b, int c) {
        return cactus_transcribe(samples.data(), n, opt(lang), opt(kw), wordTimestamps ? 1 : 0, b, c);
    });
}

JNIEXPORT jstring JNICALL
Java_app_bmax_engine_CactusNative_describe(JNIEnv* env, jobject, jbyteArray rgb, jint width, jint height,
                                           jstring options, jstring language) {
    std::string o = str(env, options), lang = str(env, language);
    jsize n = env->GetArrayLength(rgb);
    if (n != width * height * 3) return env->NewStringUTF("!ERR rgb buffer size mismatch");
    std::vector<unsigned char> px(n);
    env->GetByteArrayRegion(rgb, 0, n, reinterpret_cast<jbyte*>(px.data()));
    return withBuffer(env, "describe", [&](char* b, int c) {
        return cactus_describe(px.data(), width, height, opt(o), opt(lang), nullptr, b, c);
    });
}

JNIEXPORT jfloatArray JNICALL
Java_app_bmax_engine_CactusNative_embed(JNIEnv* env, jobject, jstring input) {
    std::string in = str(env, input);
    std::vector<float> out(4096);
    int n = cactus_embed(in.c_str(), nullptr, 0, out.data(), (int) out.size());
    if (n <= 0) return nullptr;
    if (n > (int) out.size()) n = (int) out.size();
    jfloatArray arr = env->NewFloatArray(n);
    env->SetFloatArrayRegion(arr, 0, n, out.data());
    return arr;
}

JNIEXPORT jstring JNICALL
Java_app_bmax_engine_CactusNative_lastError(JNIEnv* env, jobject) {
    const char* e = cactus_last_error();
    return env->NewStringUTF(e ? e : "");
}

}  // extern "C"
