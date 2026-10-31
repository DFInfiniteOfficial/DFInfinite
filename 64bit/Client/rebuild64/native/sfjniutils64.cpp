#include <windows.h>
#include <jni.h>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <limits>
#include "df64_paths.hpp"

static_assert(sizeof(void*) == 8, "x64 only");
static_assert(sizeof(jint) == 4, "Java/wire ints must stay 32-bit");
namespace {
void fail(JNIEnv* e, const char* kind, const char* message) {
    jclass c = e->FindClass(kind);
    if (c) { e->ThrowNew(c, message); e->DeleteLocalRef(c); }
}
std::wstring wide(JNIEnv* e, jstring s) {
    if (!s) return {};
    const jchar* p = e->GetStringChars(s, nullptr);
    if (!p) return {};
    std::wstring v(reinterpret_cast<const wchar_t*>(p), e->GetStringLength(s));
    e->ReleaseStringChars(s, p); return v;
}
jstring javaString(JNIEnv* e, const std::wstring& s) {
    return e->NewString(reinterpret_cast<const jchar*>(s.data()), static_cast<jsize>(s.size()));
}
struct KernelMutex {
    HANDLE handle;
    explicit KernelMutex(HANDLE h) : handle(h) {}
    ~KernelMutex() { if (handle) CloseHandle(handle); }
};
std::mutex tableLock;
std::unordered_map<jint, std::shared_ptr<KernelMutex>> table;
uint32_t nextToken = 1; // never recycle: stale Java handles cannot alias newly opened ones
std::shared_ptr<KernelMutex> lookup(jint id) {
    std::lock_guard<std::mutex> lock(tableLock);
    auto it = table.find(id); return it == table.end() ? nullptr : it->second;
}
jobject measure(JNIEnv* e, jstring font, jint points, jint weight, jboolean italic,
                jstring text, jint width, UINT flags) {
    if (!font || !text) return nullptr;
    auto face = wide(e, font); auto value = wide(e, text);
    if (e->ExceptionCheck()) return nullptr;
    HDC dc = CreateCompatibleDC(nullptr);
    if (!dc) return nullptr;
    // Original FUN_10001650/10001840: point size -> negative device pixels;
    // CreateFontW uses ANTIALIASED_QUALITY. Validate with original-DLL measurements.
    HFONT h = CreateFontW(-MulDiv(points, GetDeviceCaps(dc, LOGPIXELSY), 72), 0, 0, 0,
        weight, italic != 0, 0, 0, DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS,
        ANTIALIASED_QUALITY, DEFAULT_PITCH, face.c_str());
    if (!h) { DeleteDC(dc); return nullptr; }
    HGDIOBJ old = SelectObject(dc, h);
    RECT rect{0, 0, width, 0};
    int height = DrawTextExW(dc, value.data(), static_cast<int>(value.size()), &rect, flags, nullptr);
    SelectObject(dc, old); DeleteObject(h); DeleteDC(dc);
    if (!height) return nullptr; // preserve original empty-text result
    jclass c = e->FindClass("spenefett/util/SFSize");
    if (!c) return nullptr;
    jmethodID ctor = e->GetMethodID(c, "<init>", "(II)V");
    jobject result = ctor ? e->NewObject(c, ctor, static_cast<jint>(rect.right - rect.left),
                                          static_cast<jint>(rect.bottom - rect.top)) : nullptr;
    e->DeleteLocalRef(c); return result;
}
}
#define EXPORT(name) extern "C" JNIEXPORT name JNICALL
#define API(name) Java_spenefett_util_jni_SFJNIUtils_##name

EXPORT(jstring) API(getDFBasePath)(JNIEnv* e, jobject) {
    wchar_t buf[32768]{};
    DWORD n = GetEnvironmentVariableW(L"SFBASE", buf, 32768);
    // SFBASE must be exactly the client folder of the runtime root (df64_paths.hpp: DF64_PORT_DIR, else the DLL's own
    // <Client>\rebuild64\out\<build>\Release location, else the build default). Anything else - another install, the
    // 32-bit client, a sub- or parent folder - is refused.
    bool same = false;
    if (n != 0 && n < 32768) {
        std::error_code ec1, ec2;
        const auto given = std::filesystem::weakly_canonical(std::filesystem::path(std::wstring(buf, n)), ec1).lexically_normal();
        const auto root = std::filesystem::weakly_canonical(df64path::client(), ec2).lexically_normal();
        auto a = given.wstring(), b = root.wstring();
        while (a.size() > 3 && (a.back() == L'\\' || a.back() == L'/')) a.pop_back();
        while (b.size() > 3 && (b.back() == L'\\' || b.back() == L'/')) b.pop_back();
        same = !ec1 && !ec2 && !a.empty() && _wcsicmp(a.c_str(), b.c_str()) == 0;
    }
    if (!same) {
        const std::string message = "SFBASE must be the Client folder of this 64-bit install (" +
            df64path::client().u8string() + ", root from " + df64path::portSource() + ")";
        fail(e, "java/lang/SecurityException", message.c_str());
        return nullptr;
    }
    std::wstring base(buf, n);
    while (!base.empty() && (base.back() == L'\\' || base.back() == L'/')) base.pop_back();
    return javaString(e, base + L"\\Data\\Dev\\");
}
EXPORT(jstring) API(getDFRegistryValue)(JNIEnv*, jobject, jstring) {
    // The original reads HKCU\Software\Aventurine\Darkfall\<name> and returns null when the value is absent. The isolated
    // port never reads the owner's live registry key: every value is reported absent (null), which is the original
    // result on a machine without the key. Only caller seen: SFCharacterCreatorManager "AutoCreateCharacter" (ewh), where
    // null means "no auto-create" (test phase 4: the old exception aborted the client in the character creator).
    return nullptr;
}
EXPORT(void) API(sleep)(JNIEnv*, jobject, jint ms) { Sleep(static_cast<DWORD>(ms)); }
EXPORT(jint) API(getTickCount)(JNIEnv*, jobject) { return static_cast<jint>(GetTickCount()); }
EXPORT(jobject) API(getSinglelineTextSize)(JNIEnv* e, jobject, jstring font, jint points,
    jint weight, jboolean italic, jstring text) {
    return measure(e, font, points, weight, italic, text, 0, DT_CALCRECT | DT_NOPREFIX | DT_SINGLELINE);
}
EXPORT(jobject) API(getMultilineTextSize)(JNIEnv* e, jobject, jstring font, jint points,
    jint weight, jboolean italic, jstring text, jint width, jint flags) {
    // CALCRECT is mandatory in this no-window utility; do not draw onto a desktop DC.
    // DT_MODIFYSTRING is masked out: it only rewrites the text buffer (ellipsis, up to 4 extra chars, which the
    // std::wstring has no room for) and does not change the measured rectangle.
    return measure(e, font, points, weight, italic, text, width, (static_cast<UINT>(flags) & ~static_cast<UINT>(DT_MODIFYSTRING)) | DT_CALCRECT);
}
// Clipboard (Ctrl+V / Ctrl+C in the chat and text fields): Win32 CF_UNICODETEXT. Failures return null / false and never
// leave a pending Java exception. The clipboard is opened with a private message-only window as owner (with a NULL
// owner, EmptyClipboard leaves no owner and SetClipboardData fails); it is closed and the window destroyed on every path.
namespace {
struct ClipboardSession {
    HWND window = nullptr; bool open = false;
    ClipboardSession() {
        window = CreateWindowExW(0, L"STATIC", L"", 0, 0, 0, 0, 0, HWND_MESSAGE, nullptr, GetModuleHandleW(nullptr), nullptr);
        for (int attempt = 0; attempt < 10 && !open; ++attempt) {   // another process may hold it briefly
            open = OpenClipboard(window) != FALSE;
            if (!open) Sleep(2);
        }
    }
    ~ClipboardSession() { if (open) CloseClipboard(); if (window) DestroyWindow(window); }
    ClipboardSession(const ClipboardSession&) = delete; ClipboardSession& operator=(const ClipboardSession&) = delete;
};
}
EXPORT(jstring) API(clipboardRead)(JNIEnv* e, jobject) {
    std::wstring text;
    {
        ClipboardSession clipboard; if (!clipboard.open) return nullptr;
        if (!IsClipboardFormatAvailable(CF_UNICODETEXT)) return nullptr;
        HANDLE data = GetClipboardData(CF_UNICODETEXT); if (!data) return nullptr;
        const SIZE_T bytes = GlobalSize(data);
        const auto* p = static_cast<const wchar_t*>(GlobalLock(data)); if (!p) return nullptr;
        const size_t limit = bytes / sizeof(wchar_t); size_t n = 0;
        while (n < limit && p[n]) ++n;   // stop at the terminator, never past the allocation
        try { text.assign(p, n); } catch (...) { GlobalUnlock(data); return nullptr; }
        GlobalUnlock(data);
    }
    if (text.size() > static_cast<size_t>((std::numeric_limits<jsize>::max)())) return nullptr;
    jstring result = javaString(e, text);
    if (!result || e->ExceptionCheck()) { e->ExceptionClear(); return nullptr; }
    return result;
}
EXPORT(jboolean) API(clipboardWrite)(JNIEnv* e, jobject, jstring value) {
    if (!value) return JNI_FALSE;
    const jsize length = e->GetStringLength(value); if (e->ExceptionCheck()) { e->ExceptionClear(); return JNI_FALSE; }
    const jchar* chars = e->GetStringChars(value, nullptr);
    if (!chars) { if (e->ExceptionCheck()) e->ExceptionClear(); return JNI_FALSE; }
    const SIZE_T bytes = (static_cast<SIZE_T>(length) + 1) * sizeof(wchar_t);
    HGLOBAL memory = GlobalAlloc(GMEM_MOVEABLE, bytes);
    if (memory) {
        if (auto* p = static_cast<wchar_t*>(GlobalLock(memory))) {
            if (length) std::memcpy(p, chars, static_cast<size_t>(length) * sizeof(wchar_t));
            p[length] = L'\0'; GlobalUnlock(memory);
        } else { GlobalFree(memory); memory = nullptr; }
    }
    e->ReleaseStringChars(value, chars);
    if (!memory) return JNI_FALSE;
    ClipboardSession clipboard;
    if (!clipboard.open || !EmptyClipboard()) { GlobalFree(memory); return JNI_FALSE; }
    if (!SetClipboardData(CF_UNICODETEXT, memory)) { GlobalFree(memory); return JNI_FALSE; }   // on success the system owns it
    return JNI_TRUE;
}
EXPORT(jint) API(globalMutexOpen)(JNIEnv* e, jobject, jstring name) {
    if (!name) return 0;
    auto n = wide(e, name); if (e->ExceptionCheck()) return 0;
    // Private namespace: never acquire an original client's or server's named lock.
    for (auto& ch : n) if (ch == L'\\' || ch == L'/') ch = L'_';
    n = L"Local\\DFInfinite64_" + n;
    HANDLE h = CreateMutexW(nullptr, FALSE, n.c_str());
    if (!h) return 0;
    auto entry = std::make_shared<KernelMutex>(h);
    std::lock_guard<std::mutex> lock(tableLock);
    if (nextToken > static_cast<uint32_t>(std::numeric_limits<jint>::max())) return 0;
    jint id = static_cast<jint>(nextToken++);
    table.emplace(id, std::move(entry)); return id;
}
EXPORT(jboolean) API(globalMutexClose)(JNIEnv*, jobject, jint id) {
    std::lock_guard<std::mutex> lock(tableLock);
    return table.erase(id) ? JNI_TRUE : JNI_FALSE;
}
EXPORT(jboolean) API(globalMutexLock)(JNIEnv*, jobject, jint id, jint timeout) {
    auto m = lookup(id); if (!m) return JNI_FALSE;
    DWORD result = WaitForSingleObject(m->handle, static_cast<DWORD>(timeout));
    // Unlike the legacy DLL, WAIT_FAILED is not falsely reported as a successful lock.
    return result == WAIT_OBJECT_0 || result == WAIT_ABANDONED ? JNI_TRUE : JNI_FALSE;
}
EXPORT(jboolean) API(globalMutexUnlock)(JNIEnv*, jobject, jint id) {
    auto m = lookup(id); return m && ReleaseMutex(m->handle) ? JNI_TRUE : JNI_FALSE;
}
