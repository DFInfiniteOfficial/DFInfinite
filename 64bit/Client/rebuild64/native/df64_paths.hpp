#pragma once
// Folders of the 64-bit client, resolved at RUN TIME so the same natives work in the developer workspace and in a player's
// launcher play folder (<library>\x64\<id>\Client\rebuild64):
//   df64path::port()   the rebuild64 folder (out\, reports\, userdata\, config\, dx11_dev\, assets_enhanced\)
//   df64path::client() its parent, the 64bit\Client folder (SFBASE: Build, data, data_trees_v1)
//   df64path::data()   client()\data\dev\dfdata
// port() is, in this order:
//   1. the environment variable DF64_PORT_DIR (absolute, an existing folder; the launcher sets it to <play>\Client\rebuild64),
//   2. derived from the location of the binary holding this code (<port>\out\<build>\Release\<module>), when that folder
//      looks like a port (its parent holds data\dev\dfdata),
//   3. the compiled-in DF64_PORT_DIR (the developer workspace this build was configured from).
// The DF64_PORT_DIR macro is defined by rebuild64\CMakeLists.txt and every *_dev\CMakeLists.txt from their own source folder
// (CMAKE_CURRENT_SOURCE_DIR); it is only the last fallback.
#include <cstdlib>
#include <cwchar>
#include <filesystem>
#include <string>
#ifndef DF64_PORT_DIR
#error "DF64_PORT_DIR (the rebuild64 folder) must be defined by the build: see rebuild64\\CMakeLists.txt"
#endif
// Declared with the exact <windows.h> types so this header needs no <windows.h> (it is included by many files that include
// windows.h / winsock2.h in their own order); the identical redeclaration is harmless either way.
struct HINSTANCE__;
extern "C" __declspec(dllimport) int __stdcall GetModuleHandleExW(unsigned long, const wchar_t*, HINSTANCE__**);
extern "C" __declspec(dllimport) unsigned long __stdcall GetModuleFileNameW(HINSTANCE__*, wchar_t*, unsigned long);
namespace df64path {
namespace detail {
struct Root { std::filesystem::path path; const char* source; };
inline bool looksLikePort(const std::filesystem::path& p) {
    std::error_code ec;
    return std::filesystem::is_directory(p, ec) && std::filesystem::is_directory(p.parent_path() / L"data" / L"dev" / L"dfdata", ec);
}
inline std::filesystem::path moduleFile() {   // the DLL / EXE that holds this code
    HINSTANCE__* self = nullptr;
    // 0x4 = GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS, 0x2 = GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT
    if (!GetModuleHandleExW(0x4 | 0x2, reinterpret_cast<const wchar_t*>(&moduleFile), &self)) return {};
    std::wstring buffer(32768, L'\0');
    const unsigned long n = GetModuleFileNameW(self, buffer.data(), static_cast<unsigned long>(buffer.size()));
    if (n == 0 || n >= buffer.size()) return {};
    buffer.resize(n);
    return std::filesystem::path(buffer);
}
inline Root resolve() {
    wchar_t* value = nullptr; size_t length = 0;
    const bool set = _wdupenv_s(&value, &length, L"DF64_PORT_DIR") == 0 && value && *value;
    const std::filesystem::path fromEnv = set ? std::filesystem::path(value) : std::filesystem::path();
    std::free(value);
    if (set) {
        std::error_code ec;
        if (fromEnv.is_absolute() && std::filesystem::is_directory(fromEnv, ec)) {
            const auto c = std::filesystem::weakly_canonical(fromEnv, ec);
            return {(ec ? fromEnv : c).lexically_normal().make_preferred(), "DF64_PORT_DIR"};
        }
    }
    const auto module = moduleFile();
    if (!module.empty()) {   // <port>\out\<build>\Release\<module>
        const auto out = module.parent_path().parent_path().parent_path();
        if (_wcsicmp(out.filename().c_str(), L"out") == 0) {
            const auto p = out.parent_path().lexically_normal().make_preferred();
            if (looksLikePort(p)) return {p, "module location"};
        }
    }
    return {std::filesystem::path(DF64_PORT_DIR).lexically_normal().make_preferred(), "build default"};
}
inline const Root& root() { static const Root r = resolve(); return r; }
}
inline const std::filesystem::path& port() { return detail::root().path; }
inline const char* portSource() { return detail::root().source; }   // which of the three rules chose port()
inline const std::filesystem::path& client() { static const std::filesystem::path p = port().parent_path(); return p; }
inline const std::filesystem::path& data() { static const std::filesystem::path p = client() / L"data" / L"dev" / L"dfdata"; return p; }
}
