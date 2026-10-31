#include <windows.h>
#include <jni.h>
#include <filesystem>
#include <iostream>
#include <string>
#include <vector>
#include "df64_paths.hpp"

static_assert(sizeof(void*) == 8, "A real x64 executable is required");
namespace df64 {int runWorldTerrain(bool region,uint32_t frames=1,bool viewer=false,bool smoke=false,bool actor=false);}
int wmain(int argc, wchar_t** argv) {
    if(argc==2 && std::wstring(argv[1])==L"--world-stream-smoke")return df64::runWorldTerrain(false,7);
    if(argc==2 && std::wstring(argv[1])==L"--actor-frames")return df64::runWorldTerrain(true,3,false,false,true);
    if(argc==2 && std::wstring(argv[1])==L"--world-terrain")return df64::runWorldTerrain(false);
    if(argc==2 && std::wstring(argv[1])==L"--region-s18")return df64::runWorldTerrain(true);
    if(argc==2 && std::wstring(argv[1])==L"--region-frames")return df64::runWorldTerrain(true,3);
    if(argc==2 && std::wstring(argv[1])==L"--region-viewer")return df64::runWorldTerrain(true,1,true);
    if(argc==2 && std::wstring(argv[1])==L"--region-stream-smoke")return df64::runWorldTerrain(true,7,true,true);
    if(argc==2 && std::wstring(argv[1])==L"--region-viewer-smoke")return df64::runWorldTerrain(true,3,true,true);
    if (argc != 2 || std::wstring(argv[1]) != L"--self-test") {
        std::cerr << "Darkfall Infinite x64 native bootstrap: --self-test, --world-terrain, --region-s18, --region-frames, --region-viewer, --region-viewer-smoke, --region-stream-smoke, --world-stream-smoke or --actor-frames.\n"
                     "Interactive gameplay startup is not implemented.\n";
        return 2;
    }
    const std::filesystem::path root = df64path::client();
    auto port = root / L"rebuild64";
    wchar_t executable[32768]{};
    GetModuleFileNameW(nullptr, executable, 32768);
    auto bin = std::filesystem::path(executable).parent_path();
    if (std::filesystem::weakly_canonical(bin).wstring().rfind(std::filesystem::weakly_canonical(root).wstring() + L"\\", 0) != 0) {
        std::cerr << "Refusing execution outside isolated workspace\n"; return 3;
    }
    auto runtime = port / L"toolchain" / L"jdk8" / L"jre" / L"bin";
    auto vmPath = runtime / L"server" / L"jvm.dll";
    SetEnvironmentVariableW(L"SFBASE", root.c_str());
    SetEnvironmentVariableW(L"JAVA_TOOL_OPTIONS", nullptr);
    SetEnvironmentVariableW(L"_JAVA_OPTIONS", nullptr);
    SetEnvironmentVariableW(L"JDK_JAVA_OPTIONS", nullptr);
    auto tmp = port / L"tmp";
    std::filesystem::create_directories(tmp);
    SetEnvironmentVariableW(L"TEMP", tmp.c_str()); SetEnvironmentVariableW(L"TMP", tmp.c_str());
    SetCurrentDirectoryW(port.c_str());
    SetDefaultDllDirectories(LOAD_LIBRARY_SEARCH_DEFAULT_DIRS);
    AddDllDirectory(runtime.c_str()); AddDllDirectory(bin.c_str());
    HMODULE module = LoadLibraryExW(vmPath.c_str(), nullptr, LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR | LOAD_LIBRARY_SEARCH_DEFAULT_DIRS);
    if (!module) { std::cerr << "Cannot load private x64 JVM: " << GetLastError() << "\n"; return 4; }
    using CreateVM = jint(JNICALL*)(JavaVM**, void**, void*);
    auto create = reinterpret_cast<CreateVM>(GetProcAddress(module, "JNI_CreateJavaVM"));
    if (!create) return 5;
    std::vector<std::string> settings{
        "-Xms32m", "-Xmx128m", "-Xcheck:jni", "-XX:-UsePerfData",
        "-Djava.awt.headless=true", "-Ddf64.root=" + root.string(),
        "-Djava.io.tmpdir=" + tmp.string(),
        "-XX:ErrorFile=" + (port / "reports" / "hs_err_pid%p.log").string(),
        "-Djava.library.path=" + bin.string(),
        "-Djava.class.path=" + (port / "out" / "java").string() + ";" + (root / "Build" / "All" / "test1048.jar").string()
    };
    std::vector<JavaVMOption> options;
    for (auto& s : settings) options.push_back({s.data(), nullptr});
    JavaVMInitArgs args{}; args.version = JNI_VERSION_1_8;
    args.nOptions = static_cast<jint>(options.size()); args.options = options.data(); args.ignoreUnrecognized = JNI_FALSE;
    JavaVM* vm = nullptr; JNIEnv* env = nullptr;
    jint status = create(&vm, reinterpret_cast<void**>(&env), &args);
    if (status != JNI_OK) { std::cerr << "JVM creation failed " << status << "\n"; return 6; }
    std::cout << "Native bootstrap: pointer_bits=" << sizeof(void*) * 8 << "\n";
    jclass c = env->FindClass("df64/NativeBoundaryTest");
    jmethodID main = c ? env->GetStaticMethodID(c, "run", "()V") : nullptr;
    if (main) env->CallStaticVoidMethod(c, main);
    bool failed = env->ExceptionCheck() != JNI_FALSE;
    if (failed) env->ExceptionDescribe();
    if (c) env->DeleteLocalRef(c);
    vm->DestroyJavaVM();
    return failed || !main ? 7 : 0;
}
