// Derived from RikkaApps/Shizuku v13.6.0, manager/src/main/jni/adb_pairing.cpp.
// Apache-2.0. SimDisguise uses only the pairing client, no peer or credential logging.
#include <jni.h>
#include <cstdint>
#include <cstring>
#include <cstdlib>
#include <openssl/aead.h>
#include <openssl/mem.h>
#include <openssl/curve25519.h>
#include <openssl/evp.h>
#include <openssl/hkdf.h>

// sizeof() includes the terminating NUL used by Android's SPAKE2 pairing protocol.
static const uint8_t kClientName[] = "adb pair client";
static const uint8_t kServerName[] = "adb pair server";
static constexpr size_t kHkdfKeyLength = 16;
static constexpr size_t kMaxPayload = 16384;

struct PairingContextNative {
    SPAKE2_CTX *spake2_ctx;
    uint8_t key[SPAKE2_MAX_MSG_SIZE];
    size_t key_size;
    EVP_AEAD_CTX *aes_ctx;
    uint64_t dec_sequence;
    uint64_t enc_sequence;
};

static jlong PairingContext_Constructor(JNIEnv *env, jclass, jbyteArray jPassword) {
    if (env->GetArrayLength(jPassword) != 70) return 0;
    auto ctx = static_cast<PairingContextNative *>(calloc(1, sizeof(PairingContextNative)));
    if (!ctx) return 0;
    ctx->spake2_ctx = SPAKE2_CTX_new(spake2_role_alice, kClientName, sizeof(kClientName),
                                    kServerName, sizeof(kServerName));
    uint8_t password[70];
    env->GetByteArrayRegion(jPassword, 0, sizeof(password), reinterpret_cast<jbyte *>(password));
    bool ok = !env->ExceptionCheck() && ctx->spake2_ctx &&
        SPAKE2_generate_msg(ctx->spake2_ctx, ctx->key, &ctx->key_size,
                           sizeof(ctx->key), password, sizeof(password)) == 1;
    OPENSSL_cleanse(password, sizeof(password));
    if (!ok || ctx->key_size == 0) {
        if (ctx->spake2_ctx) SPAKE2_CTX_free(ctx->spake2_ctx);
        free(ctx);
        return 0;
    }
    return reinterpret_cast<jlong>(ctx);
}

static jbyteArray byteArray(JNIEnv *env, const uint8_t *src, size_t size) {
    auto result = env->NewByteArray(static_cast<jsize>(size));
    if (result) env->SetByteArrayRegion(result, 0, static_cast<jsize>(size),
                                        reinterpret_cast<const jbyte *>(src));
    return result;
}

static jbyteArray PairingContext_Msg(JNIEnv *env, jobject, jlong ptr) {
    auto ctx = reinterpret_cast<PairingContextNative *>(ptr);
    return byteArray(env, ctx->key, ctx->key_size);
}

static jboolean PairingContext_InitCipher(JNIEnv *env, jobject, jlong ptr, jbyteArray jTheirMsg) {
    auto ctx = reinterpret_cast<PairingContextNative *>(ptr);
    auto size = env->GetArrayLength(jTheirMsg);
    if (size <= 0 || size > SPAKE2_MAX_MSG_SIZE || ctx->aes_ctx) return JNI_FALSE;
    uint8_t message[SPAKE2_MAX_MSG_SIZE];
    env->GetByteArrayRegion(jTheirMsg, 0, size, reinterpret_cast<jbyte *>(message));
    if (env->ExceptionCheck()) return JNI_FALSE;

    size_t material_size = 0;
    uint8_t material[SPAKE2_MAX_KEY_SIZE], key[kHkdfKeyLength];
    const uint8_t info[] = "adb pairing_auth aes-128-gcm key";
    bool ok = SPAKE2_process_msg(ctx->spake2_ctx, material, &material_size,
                                  sizeof(material), message, size) == 1 &&
              HKDF(key, sizeof(key), EVP_sha256(), material, material_size, nullptr, 0,
                   info, sizeof(info) - 1) == 1;
    if (ok) {
        ctx->aes_ctx = EVP_AEAD_CTX_new(EVP_aead_aes_128_gcm(), key, sizeof(key),
                                       EVP_AEAD_DEFAULT_TAG_LENGTH);
    }
    OPENSSL_cleanse(material, sizeof(material));
    OPENSSL_cleanse(key, sizeof(key));
    return ctx->aes_ctx ? JNI_TRUE : JNI_FALSE;
}

static jbyteArray transform(JNIEnv *env, jlong ptr, jbyteArray input, bool encrypt) {
    auto ctx = reinterpret_cast<PairingContextNative *>(ptr);
    auto in_size = env->GetArrayLength(input);
    if (!ctx->aes_ctx || in_size <= 0 || static_cast<size_t>(in_size) > kMaxPayload) return nullptr;
    auto in = env->GetByteArrayElements(input, nullptr);
    if (!in) return nullptr;
    auto &sequence = encrypt ? ctx->enc_sequence : ctx->dec_sequence;
    uint8_t nonce[12] = {};
    memcpy(nonce, &sequence, sizeof(sequence));
    uint8_t out[kMaxPayload + 16];
    auto data = reinterpret_cast<const uint8_t *>(in);
    size_t written = 0;
    int ok = encrypt
        ? EVP_AEAD_CTX_seal(ctx->aes_ctx, out, &written, sizeof(out), nonce, sizeof(nonce),
                            data, in_size, nullptr, 0)
        : EVP_AEAD_CTX_open(ctx->aes_ctx, out, &written, sizeof(out), nonce, sizeof(nonce),
                            data, in_size, nullptr, 0);
    env->ReleaseByteArrayElements(input, in, JNI_ABORT);
    if (ok) ++sequence;
    auto result = ok ? byteArray(env, out, written) : nullptr;
    OPENSSL_cleanse(out, sizeof(out));
    return result;
}

static jbyteArray PairingContext_Encrypt(JNIEnv *env, jobject, jlong ptr, jbyteArray data) {
    return transform(env, ptr, data, true);
}

static jbyteArray PairingContext_Decrypt(JNIEnv *env, jobject, jlong ptr, jbyteArray data) {
    return transform(env, ptr, data, false);
}

static void PairingContext_Destroy(JNIEnv *, jobject, jlong ptr) {
    auto ctx = reinterpret_cast<PairingContextNative *>(ptr);
    if (!ctx) return;
    SPAKE2_CTX_free(ctx->spake2_ctx);
    if (ctx->aes_ctx) EVP_AEAD_CTX_free(ctx->aes_ctx);
    OPENSSL_cleanse(ctx, sizeof(*ctx));
    free(ctx);
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    const JNINativeMethod methods[] = {
        {"nativeConstructor", "([B)J",  reinterpret_cast<void *>(PairingContext_Constructor)},
        {"nativeMsg",         "(J)[B",  reinterpret_cast<void *>(PairingContext_Msg)},
        {"nativeInitCipher",  "(J[B)Z", reinterpret_cast<void *>(PairingContext_InitCipher)},
        {"nativeEncrypt",     "(J[B)[B",reinterpret_cast<void *>(PairingContext_Encrypt)},
        {"nativeDecrypt",     "(J[B)[B",reinterpret_cast<void *>(PairingContext_Decrypt)},
        {"nativeDestroy",     "(J)V",   reinterpret_cast<void *>(PairingContext_Destroy)}
    };
    auto cls = env->FindClass("io/github/draper002/simdisguise/adb/PairingContext");
    if (!cls || env->RegisterNatives(cls, methods, sizeof(methods) / sizeof(methods[0])) != JNI_OK)
        return JNI_ERR;
    return JNI_VERSION_1_6;
}
