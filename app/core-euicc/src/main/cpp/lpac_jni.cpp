// talk-e: the lpac jni shim.
//
// libeuicc is lgpl-2.1, so it is linked as a shared library rather than
// compiled into the app: `System.loadLibrary` is dynamic linking, which keeps
// the ui free to be proprietary (spec section 1).
//
// lpac asks its host for two things and nothing else:
//   * apdu, through `struct euicc_apdu_interface` (connect / channel / transmit)
//   * http, through `struct euicc_http_interface` (one post, for es9p)
//
// both are implemented on the kotlin side, so the same libeuicc drives the
// phone's own sim slot, a usb-c reader, and okhttp. no libcurl, no driver
// plugins, no pcsc on android.

#include <jni.h>

#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

// lpac's headers are plain C with no `extern "C"` guards, so they have to be
// included as C here or every symbol comes out mangled and the .so fails to link.
extern "C" {
#include <cjson-ext/cJSON_ex.h>

#include <euicc/es10a.h>
#include <euicc/es10b.h>
#include <euicc/es10c.h>
#include <euicc/es10c_ex.h>
#include <euicc/es9p.h>
#include <euicc/euicc.h>
#include <euicc/tostr.h>
}

namespace {

/// everything the callbacks need to reach back into kotlin.
struct bridge {
    JNIEnv *env = nullptr;
    jobject session = nullptr;
    jmethodID transmit = nullptr;
    jmethodID open_channel = nullptr;
    jmethodID close_channel = nullptr;
    jmethodID http_transmit = nullptr;
    /// the first exception kotlin threw, re-thrown once lpac has unwound
    jthrowable pending = nullptr;
};

/// lpac's apdu and http interfaces carry their own `userdata`, but the interface
/// structs are `const` and shared, so the per-call bridge is parked here instead.
/// lpac runs entirely on the calling thread, so one thread_local is enough.
thread_local bridge *active = nullptr;

/// sets `active` for the duration of one JNI call, and puts it back afterwards
struct active_scope {
    bridge *previous;
    explicit active_scope(bridge *b) : previous(active) { active = b; }
    ~active_scope() { active = previous; }
};

std::string utf8(JNIEnv *env, jstring value) {
    if (value == nullptr) {
        return std::string();
    }
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string out = chars != nullptr ? std::string(chars) : std::string();
    if (chars != nullptr) {
        env->ReleaseStringUTFChars(value, chars);
    }
    return out;
}

void keep_pending(bridge *b) {
    if (b->pending == nullptr) {
        b->pending = b->env->ExceptionOccurred();
    }
    b->env->ExceptionClear();
}

bool rethrow_pending(bridge *b) {
    if (b->pending == nullptr) {
        return false;
    }
    b->env->Throw(b->pending);
    b->env->DeleteLocalRef(b->pending);
    b->pending = nullptr;
    return true;
}

void throw_state(JNIEnv *env, const std::string &message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type != nullptr) {
        env->ThrowNew(type, message.c_str());
        env->DeleteLocalRef(type);
    }
}

/// resolve the kotlin callbacks once per call
bool bind(JNIEnv *env, jobject session, bridge *b) {
    b->env = env;
    b->session = session;
    jclass type = env->GetObjectClass(session);
    if (type == nullptr) {
        return false;
    }
    b->transmit = env->GetMethodID(type, "transmit", "([B)[B");
    b->open_channel = env->GetMethodID(type, "openLogicalChannel", "([B)I");
    b->close_channel = env->GetMethodID(type, "closeLogicalChannel", "(I)V");
    b->http_transmit = env->GetMethodID(type, "httpTransmit", "(Ljava/lang/String;[Ljava/lang/String;[BI)[B");
    env->DeleteLocalRef(type);
    if (b->transmit == nullptr || b->open_channel == nullptr || b->close_channel == nullptr ||
        b->http_transmit == nullptr) {
        keep_pending(b);
        return false;
    }
    return true;
}

// ---------------------------------------------------------------------------
// apdu interface

int apdu_connect(struct euicc_ctx *) {
    // the transport is already open: the card answered before we got here
    return 0;
}

void apdu_disconnect(struct euicc_ctx *) {
}

int apdu_open_channel(struct euicc_ctx *, const uint8_t *aid, uint8_t aid_len) {
    bridge *b = active;
    if (b == nullptr) {
        return -1;
    }
    JNIEnv *env = b->env;

    jbyteArray array = env->NewByteArray(aid_len);
    if (array == nullptr) {
        keep_pending(b);
        return -1;
    }
    env->SetByteArrayRegion(array, 0, aid_len, reinterpret_cast<const jbyte *>(aid));
    jint channel = env->CallIntMethod(b->session, b->open_channel, array);
    env->DeleteLocalRef(array);
    if (env->ExceptionCheck()) {
        keep_pending(b);
        return -1;
    }
    if (channel < 0) {
        return -1;
    }
    return channel;
}

void apdu_close_channel(struct euicc_ctx *, uint8_t channel) {
    bridge *b = active;
    if (b == nullptr) {
        return;
    }
    b->env->CallVoidMethod(b->session, b->close_channel, static_cast<jint>(channel));
    if (b->env->ExceptionCheck()) {
        keep_pending(b);
    }
}

int apdu_transmit(struct euicc_ctx *, uint8_t **rx, uint32_t *rx_len, const uint8_t *tx, uint32_t tx_len) {
    bridge *b = active;
    if (b == nullptr) {
        return -1;
    }
    JNIEnv *env = b->env;

    jbyteArray request = env->NewByteArray(tx_len);
    if (request == nullptr) {
        keep_pending(b);
        return -1;
    }
    env->SetByteArrayRegion(request, 0, tx_len, reinterpret_cast<const jbyte *>(tx));

    auto response = static_cast<jbyteArray>(env->CallObjectMethod(b->session, b->transmit, request));
    env->DeleteLocalRef(request);
    if (env->ExceptionCheck()) {
        keep_pending(b);
        return -1;
    }
    if (response == nullptr) {
        return -1;
    }

    jsize len = env->GetArrayLength(response);
    auto *buffer = static_cast<uint8_t *>(malloc(len > 0 ? static_cast<size_t>(len) : 1));
    if (buffer == nullptr) {
        env->DeleteLocalRef(response);
        return -1;
    }
    env->GetByteArrayRegion(response, 0, len, reinterpret_cast<jbyte *>(buffer));
    env->DeleteLocalRef(response);

    *rx = buffer;
    *rx_len = static_cast<uint32_t>(len);
    return 0;
}

const struct euicc_apdu_interface kApduInterface = {
    apdu_connect,
    apdu_disconnect,
    apdu_open_channel,
    apdu_close_channel,
    apdu_transmit,
    nullptr,
};

// ---------------------------------------------------------------------------
// http interface

int http_transmit(struct euicc_ctx *, const char *url, uint32_t *rcode, uint8_t **rx, uint32_t *rx_len,
                  const uint8_t *tx, uint32_t tx_len, const char **headers) {
    bridge *b = active;
    if (b == nullptr) {
        return -1;
    }
    JNIEnv *env = b->env;

    jstring jurl = env->NewStringUTF(url);
    if (jurl == nullptr) {
        keep_pending(b);
        return -1;
    }

    size_t count = 0;
    while (headers != nullptr && headers[count] != nullptr) {
        count++;
    }
    jclass string_class = env->FindClass("java/lang/String");
    if (string_class == nullptr) {
        env->DeleteLocalRef(jurl);
        keep_pending(b);
        return -1;
    }
    jobjectArray jheaders = env->NewObjectArray(static_cast<jsize>(count), string_class, nullptr);
    env->DeleteLocalRef(string_class);
    if (jheaders == nullptr) {
        env->DeleteLocalRef(jurl);
        keep_pending(b);
        return -1;
    }
    for (size_t i = 0; i < count; i++) {
        jstring header = env->NewStringUTF(headers[i]);
        if (header == nullptr) {
            env->DeleteLocalRef(jurl);
            env->DeleteLocalRef(jheaders);
            keep_pending(b);
            return -1;
        }
        env->SetObjectArrayElement(jheaders, static_cast<jsize>(i), header);
        env->DeleteLocalRef(header);
    }

    jbyteArray body = env->NewByteArray(tx_len);
    if (body == nullptr) {
        env->DeleteLocalRef(jurl);
        env->DeleteLocalRef(jheaders);
        keep_pending(b);
        return -1;
    }
    env->SetByteArrayRegion(body, 0, tx_len, reinterpret_cast<const jbyte *>(tx));

    jintArray status_out = env->NewIntArray(1);
    if (status_out == nullptr) {
        env->DeleteLocalRef(jurl);
        env->DeleteLocalRef(jheaders);
        env->DeleteLocalRef(body);
        keep_pending(b);
        return -1;
    }

    auto response = static_cast<jbyteArray>(
        env->CallObjectMethod(b->session, b->http_transmit, jurl, jheaders, body, status_out));
    env->DeleteLocalRef(jurl);
    env->DeleteLocalRef(jheaders);
    env->DeleteLocalRef(body);

    if (env->ExceptionCheck()) {
        env->DeleteLocalRef(status_out);
        keep_pending(b);
        return -1;
    }

    jint status = 0;
    env->GetIntArrayRegion(status_out, 0, 1, &status);
    env->DeleteLocalRef(status_out);
    *rcode = static_cast<uint32_t>(status);

    if (response == nullptr) {
        *rx = nullptr;
        *rx_len = 0;
        return 0;
    }

    jsize len = env->GetArrayLength(response);
    auto *buffer = static_cast<uint8_t *>(malloc(len > 0 ? static_cast<size_t>(len) : 1));
    if (buffer == nullptr) {
        env->DeleteLocalRef(response);
        return -1;
    }
    env->GetByteArrayRegion(response, 0, len, reinterpret_cast<jbyte *>(buffer));
    env->DeleteLocalRef(response);

    *rx = buffer;
    *rx_len = static_cast<uint32_t>(len);
    return 0;
}

const struct euicc_http_interface kHttpInterface = {
    http_transmit,
    nullptr,
};

// ---------------------------------------------------------------------------
// helpers

bool start_card(bridge *b, struct euicc_ctx *ctx) {
    (void)b;  // the callbacks reach it through `active`
    std::memset(ctx, 0, sizeof(*ctx));
    ctx->apdu.interface = &kApduInterface;
    ctx->http.interface = &kHttpInterface;
    return euicc_init(ctx) == 0;
}

void stop_card(struct euicc_ctx *ctx) {
    euicc_fini(ctx);
    euicc_http_cleanup(ctx);
}

/// the card's own status message when there is one, otherwise the step name
std::string describe(struct euicc_ctx *ctx, const char *step) {
    std::string message = step;
    if (ctx->http.status.message[0] != '\0') {
        message += ": ";
        message += ctx->http.status.message;
    }
    return message;
}

std::vector<std::string> split(const std::string &value, char separator) {
    std::vector<std::string> parts;
    std::string current;
    for (char c : value) {
        if (c == separator) {
            parts.push_back(current);
            current.clear();
        } else {
            current.push_back(c);
        }
    }
    parts.push_back(current);
    return parts;
}

jstring take_json(JNIEnv *env, cJSON *json) {
    jstring out = nullptr;
    if (json == nullptr) {
        return nullptr;
    }
    char *printed = cJSON_PrintUnformatted(json);
    if (printed != nullptr) {
        out = env->NewStringUTF(printed);
        cJSON_free(printed);
    }
    cJSON_Delete(json);
    return out;
}

/// "" means success; anything else is a message the ui shows as-is
jstring ok_or_null(JNIEnv *env) {
    return env->NewStringUTF("");
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL Java_com_talke_euicc_LpacNative_nativeVersion(JNIEnv *env, jclass) {
    return env->NewStringUTF("libeuicc (jni)");
}

JNIEXPORT jstring JNICALL Java_com_talke_euicc_LpacNative_nativeChipInfo(JNIEnv *env, jclass, jobject session) {
    bridge b{};
    if (!bind(env, session, &b)) {
        rethrow_pending(&b);
        return nullptr;
    }
    active_scope scope(&b);

    struct euicc_ctx ctx;
    if (!start_card(&b, &ctx)) {
        if (rethrow_pending(&b)) {
            return nullptr;
        }
        throw_state(env, "the card would not open its management channel");
        return nullptr;
    }

    jstring out = nullptr;
    char *eid = nullptr;
    struct es10c_ex_euiccinfo2 info;
    std::memset(&info, 0, sizeof(info));

    if (es10c_get_eid(&ctx, &eid) != 0) {
        throw_state(env, describe(&ctx, "es10c_get_eid"));
    } else {
        es10c_ex_get_euiccinfo2(&ctx, &info);  // best effort, not every card answers

        cJSON *json = cJSON_CreateObject();
        cJSON_AddStringToObject(json, "eid", eid != nullptr ? eid : "");
        cJSON_AddNumberToObject(json, "freeNvram", static_cast<double>(info.extCardResource.freeNonVolatileMemory));
        cJSON_AddNumberToObject(json, "freeVolatileMemory", static_cast<double>(info.extCardResource.freeVolatileMemory));
        cJSON_AddNumberToObject(json, "installedApplications",
                                static_cast<double>(info.extCardResource.installedApplication));
        if (info.sasAcreditationNumber != nullptr) {
            cJSON_AddStringToObject(json, "sasAccreditation", info.sasAcreditationNumber);
        }
        if (info.profileVersion != nullptr) {
            cJSON_AddStringToObject(json, "profileVersion", info.profileVersion);
        }
        if (info.euiccFirmwareVer != nullptr) {
            cJSON_AddStringToObject(json, "firmwareVersion", info.euiccFirmwareVer);
        }
        out = take_json(env, json);
    }

    free(eid);
    es10c_ex_euiccinfo2_free(&info);
    stop_card(&ctx);
    return out;
}

JNIEXPORT jstring JNICALL Java_com_talke_euicc_LpacNative_nativeProfileList(JNIEnv *env, jclass, jobject session) {
    bridge b{};
    if (!bind(env, session, &b)) {
        rethrow_pending(&b);
        return nullptr;
    }
    active_scope scope(&b);

    struct euicc_ctx ctx;
    if (!start_card(&b, &ctx)) {
        if (rethrow_pending(&b)) {
            return nullptr;
        }
        throw_state(env, "the card would not open its management channel");
        return nullptr;
    }

    jstring out = nullptr;
    struct es10c_profile_info_list *list = nullptr;
    if (es10c_get_profiles_info(&ctx, &list) != 0) {
        throw_state(env, describe(&ctx, "es10c_get_profiles_info"));
    } else {
        cJSON *array = cJSON_CreateArray();
        for (struct es10c_profile_info_list *profile = list; profile != nullptr; profile = profile->next) {
            cJSON *item = cJSON_CreateObject();
            cJSON_AddStringToObject(item, "iccid", profile->iccid);
            const char *state = euicc_profilestate2str(profile->profileState);
            const char *klass = euicc_profileclass2str(profile->profileClass);
            cJSON_AddStringToObject(item, "profileState", state != nullptr ? state : "unknown");
            cJSON_AddStringToObject(item, "profileClass", klass != nullptr ? klass : "unknown");
            if (profile->profileNickname != nullptr) {
                cJSON_AddStringToObject(item, "nickname", profile->profileNickname);
            }
            if (profile->serviceProviderName != nullptr) {
                cJSON_AddStringToObject(item, "serviceProviderName", profile->serviceProviderName);
            }
            if (profile->profileName != nullptr) {
                cJSON_AddStringToObject(item, "profileName", profile->profileName);
            }
            cJSON_AddItemToArray(array, item);
        }
        es10c_profile_info_list_free_all(list);
        out = take_json(env, array);
    }

    stop_card(&ctx);
    return out;
}

JNIEXPORT jstring JNICALL Java_com_talke_euicc_LpacNative_nativeProfileDownload(JNIEnv *env, jclass, jobject session,
                                                                               jstring activation_code,
                                                                               jstring confirm_code,
                                                                               jstring nickname) {
    bridge b{};
    if (!bind(env, session, &b)) {
        rethrow_pending(&b);
        return nullptr;
    }
    active_scope scope(&b);

    const std::string code = utf8(env, activation_code);
    const std::string confirm = utf8(env, confirm_code);
    const std::string name = utf8(env, nickname);

    // gsma sgp.22 4.1: LPA:<version>$<sm-dp+>$<matching-id>[$<oid>[$<confirm flag>]]
    const std::vector<std::string> parts = split(code, '$');
    if (parts.size() < 3 || parts[1].empty() || parts[2].empty()) {
        throw_state(env, "that is not an activation code: it needs an sm-dp+ address and a matching id");
        return nullptr;
    }
    const std::string &smdp = parts[1];
    const std::string &matching_id = parts[2];

    struct euicc_ctx ctx;
    if (!start_card(&b, &ctx)) {
        if (rethrow_pending(&b)) {
            return nullptr;
        }
        throw_state(env, "the card would not open its management channel");
        return nullptr;
    }

    ctx.http.server_address = smdp.c_str();

    struct es10b_load_bound_profile_package_result result;
    std::memset(&result, 0, sizeof(result));

    const char *step = nullptr;
    if (es10b_get_euicc_challenge_and_info(&ctx) != 0) {
        step = "es10b_get_euicc_challenge_and_info";
    } else if (es9p_initiate_authentication(&ctx) != 0) {
        step = "es9p_initiate_authentication";
    } else if (es10b_authenticate_server(&ctx, matching_id.c_str(), nullptr) != 0) {
        step = "es10b_authenticate_server";
    } else if (es9p_authenticate_client(&ctx) != 0) {
        step = "es9p_authenticate_client";
    } else if (es9p_get_bound_profile_package(&ctx) != 0) {
        step = "es9p_get_bound_profile_package";
    } else if (es10b_load_bound_profile_package(&ctx, &result) != 0) {
        step = "es10b_load_bound_profile_package";
    }

    jstring out = nullptr;
    if (step != nullptr) {
        // a half open download session holds the card's session slot, so close it
        es9p_cancel_session(&ctx);
        throw_state(env, describe(&ctx, step));
    } else {
        if (!name.empty() && result.iccid != nullptr) {
            // the nickname only sticks once the profile exists on the card
            es10c_set_nickname(&ctx, result.iccid, name.c_str());
        }
        out = ok_or_null(env);
    }

    free(result.iccid);
    stop_card(&ctx);
    return out;
}

JNIEXPORT jstring JNICALL Java_com_talke_euicc_LpacNative_nativeProfileEnable(JNIEnv *env, jclass, jobject session,
                                                                             jstring iccid, jboolean enable) {
    bridge b{};
    if (!bind(env, session, &b)) {
        rethrow_pending(&b);
        return nullptr;
    }
    active_scope scope(&b);

    const std::string id = utf8(env, iccid);
    if (id.empty()) {
        throw_state(env, "which profile? the iccid is empty");
        return nullptr;
    }

    struct euicc_ctx ctx;
    if (!start_card(&b, &ctx)) {
        if (rethrow_pending(&b)) {
            return nullptr;
        }
        throw_state(env, "the card would not open its management channel");
        return nullptr;
    }

    // refreshFlag 1 asks the card to run the refresh procedure, which is what
    // makes the new profile actually take the modem
    const int ret = enable != 0 ? es10c_enable_profile(&ctx, id.c_str(), 1) : es10c_disable_profile(&ctx, id.c_str(), 1);

    jstring out = nullptr;
    if (ret != 0) {
        throw_state(env, describe(&ctx, enable != 0 ? "es10c_enable_profile" : "es10c_disable_profile"));
    } else {
        out = ok_or_null(env);
    }

    stop_card(&ctx);
    return out;
}

JNIEXPORT jstring JNICALL Java_com_talke_euicc_LpacNative_nativeProfileNickname(JNIEnv *env, jclass, jobject session,
                                                                               jstring iccid, jstring nickname) {
    bridge b{};
    if (!bind(env, session, &b)) {
        rethrow_pending(&b);
        return nullptr;
    }
    active_scope scope(&b);

    const std::string id = utf8(env, iccid);
    const std::string name = utf8(env, nickname);

    struct euicc_ctx ctx;
    if (!start_card(&b, &ctx)) {
        if (rethrow_pending(&b)) {
            return nullptr;
        }
        throw_state(env, "the card would not open its management channel");
        return nullptr;
    }

    const int ret = es10c_set_nickname(&ctx, id.c_str(), name.c_str());
    jstring out = nullptr;
    if (ret != 0) {
        throw_state(env, describe(&ctx, "es10c_set_nickname"));
    } else {
        out = ok_or_null(env);
    }

    stop_card(&ctx);
    return out;
}

JNIEXPORT jstring JNICALL Java_com_talke_euicc_LpacNative_nativeProfileDelete(JNIEnv *env, jclass, jobject session,
                                                                             jstring iccid) {
    bridge b{};
    if (!bind(env, session, &b)) {
        rethrow_pending(&b);
        return nullptr;
    }
    active_scope scope(&b);

    const std::string id = utf8(env, iccid);

    struct euicc_ctx ctx;
    if (!start_card(&b, &ctx)) {
        if (rethrow_pending(&b)) {
            return nullptr;
        }
        throw_state(env, "the card would not open its management channel");
        return nullptr;
    }

    const int ret = es10c_delete_profile(&ctx, id.c_str());
    jstring out = nullptr;
    if (ret != 0) {
        throw_state(env, describe(&ctx, "es10c_delete_profile"));
    } else {
        out = ok_or_null(env);
    }

    stop_card(&ctx);
    return out;
}

}  // extern "C"
