#include <jni.h>
#include <string>
#include <vector>
#include <unistd.h>
#include <sys/wait.h>
#include <sys/prctl.h>
#include <sched.h>
#include <fcntl.h>
#include <signal.h>
#include <cstdlib>
#include <android/log.h>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "HitmanNative", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "HitmanNative", __VA_ARGS__)

static pid_t g_wine_pid  = -1;
static pid_t g_pulse_pid = -1;
static pid_t g_lorie_pid = -1;
static int   g_log_pipe[2] = {-1, -1};

// تثبيت العملية على أنوية Helio G99 مع تفضيل أنوية Cortex-A76 (6 و 7)
static void applyHelioG99Affinity() {
    cpu_set_t cpuset;
    CPU_ZERO(&cpuset);
    for (int i = 0; i < 8; ++i) {
        CPU_SET(i, &cpuset);
    }
    sched_setaffinity(0, sizeof(cpu_set_t), &cpuset);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_hitmanemu_core_ContainerLauncher_nativeStartPulseAudio(
        JNIEnv* env, jobject,
        jstring jPulseBin, jstring jConfPath, jstring jLibDir, jstring jRuntimeDir) {

    const char* pulseBin = env->GetStringUTFChars(jPulseBin, nullptr);
    const char* confPath = env->GetStringUTFChars(jConfPath, nullptr);
    const char* libDir   = env->GetStringUTFChars(jLibDir, nullptr);
    const char* runDir   = env->GetStringUTFChars(jRuntimeDir, nullptr);

    pid_t pid = fork();
    if (pid == 0) {
        prctl(PR_SET_PDEATHSIG, SIGKILL);
        setenv("LD_LIBRARY_PATH", libDir, 1);
        setenv("XDG_RUNTIME_DIR", runDir, 1);
        setenv("HOME", runDir, 1);
        setenv("TMPDIR", runDir, 1);

        execl(pulseBin, "pulseaudio",
              "--start=no",
              "--exit-idle-time=-1",
              "--disable-shm=yes",
              "-n", "-F", confPath,
              nullptr);
        _exit(127);
    }

    g_pulse_pid = pid;
    env->ReleaseStringUTFChars(jPulseBin, pulseBin);
    env->ReleaseStringUTFChars(jConfPath, confPath);
    env->ReleaseStringUTFChars(jLibDir, libDir);
    env->ReleaseStringUTFChars(jRuntimeDir, runDir);
    LOGI("PulseAudio started PID=%d", pid);
    return pid;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_hitmanemu_core_ContainerLauncher_nativeStartXServer(
        JNIEnv* env, jobject,
        jstring jApkPath, jstring jNativeLibDir, jstring jTmpDir) {

    const char* apkPath   = env->GetStringUTFChars(jApkPath, nullptr);
    const char* nativeDir = env->GetStringUTFChars(jNativeLibDir, nullptr);
    const char* tmpDir    = env->GetStringUTFChars(jTmpDir, nullptr);

    pid_t pid = fork();
    if (pid == 0) {
        prctl(PR_SET_PDEATHSIG, SIGKILL);
        setenv("CLASSPATH", apkPath, 1);
        setenv("LD_LIBRARY_PATH", nativeDir, 1);
        setenv("TMPDIR", tmpDir, 1);
        setenv("XKB_CONFIG_ROOT", tmpDir, 1);

        execl("/system/bin/app_process", "/system/bin/app_process",
              "/", "com.termux.x11.CmdEntryPoint", ":0", "-ac", "-nolock",
              nullptr);
        _exit(127);
    }

    g_lorie_pid = pid;
    env->ReleaseStringUTFChars(jApkPath, apkPath);
    env->ReleaseStringUTFChars(jNativeLibDir, nativeDir);
    env->ReleaseStringUTFChars(jTmpDir, tmpDir);
    LOGI("Lorie X11 server started PID=%d", pid);
    return pid;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_hitmanemu_core_ContainerLauncher_nativeLaunchGame(
        JNIEnv* env, jobject,
        jstring jExecPath,
        jobjectArray jArgs,
        jobjectArray jEnvVars,
        jstring jWorkDir) {

    if (g_log_pipe[0] >= 0) { close(g_log_pipe[0]); g_log_pipe[0] = -1; }
    if (g_log_pipe[1] >= 0) { close(g_log_pipe[1]); g_log_pipe[1] = -1; }

    if (pipe(g_log_pipe) != 0) {
        LOGE("Failed to create pipe");
        return -1;
    }

    const char* execPath = env->GetStringUTFChars(jExecPath, nullptr);
    const char* workDir  = env->GetStringUTFChars(jWorkDir, nullptr);

    jsize argCount = env->GetArrayLength(jArgs);
    std::vector<std::string> argsVec;
    std::vector<char*> argvPtrs;
    argsVec.reserve(argCount);
    for (jsize i = 0; i < argCount; ++i) {
        auto jStr = (jstring)env->GetObjectArrayElement(jArgs, i);
        const char* cStr = env->GetStringUTFChars(jStr, nullptr);
        argsVec.emplace_back(cStr);
        env->ReleaseStringUTFChars(jStr, cStr);
        env->DeleteLocalRef(jStr);
    }
    for (auto& s : argsVec) argvPtrs.push_back(const_cast<char*>(s.c_str()));
    argvPtrs.push_back(nullptr);

    jsize envCount = env->GetArrayLength(jEnvVars);
    std::vector<std::string> envVec;
    std::vector<char*> envPtrs;
    envVec.reserve(envCount);
    for (jsize i = 0; i < envCount; ++i) {
        auto jStr = (jstring)env->GetObjectArrayElement(jEnvVars, i);
        const char* cStr = env->GetStringUTFChars(jStr, nullptr);
        envVec.emplace_back(cStr);
        env->ReleaseStringUTFChars(jStr, cStr);
        env->DeleteLocalRef(jStr);
    }
    for (auto& s : envVec) envPtrs.push_back(const_cast<char*>(s.c_str()));
    envPtrs.push_back(nullptr);

    pid_t pid = fork();
    if (pid == 0) {
        prctl(PR_SET_PDEATHSIG, SIGKILL);
        setpgid(0, 0);
        applyHelioG99Affinity();

        close(g_log_pipe[0]);
        dup2(g_log_pipe[1], STDOUT_FILENO);
        dup2(g_log_pipe[1], STDERR_FILENO);
        close(g_log_pipe[1]);

        if (chdir(workDir) != 0) {
            LOGE("chdir failed to %s", workDir);
        }

        execve(execPath, argvPtrs.data(), envPtrs.data());
        _exit(127);
    }

    close(g_log_pipe[1]);
    g_log_pipe[1] = -1;
    fcntl(g_log_pipe[0], F_SETFL, O_NONBLOCK);
    g_wine_pid = pid;

    env->ReleaseStringUTFChars(jExecPath, execPath);
    env->ReleaseStringUTFChars(jWorkDir, workDir);
    LOGI("Game launched PID=%d", pid);
    return pid;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_hitmanemu_core_ContainerLauncher_nativeReadLogChunk(JNIEnv* env, jobject) {
    if (g_log_pipe[0] < 0) return env->NewStringUTF("");
    char buf[2048];
    ssize_t n = read(g_log_pipe[0], buf, sizeof(buf) - 1);
    if (n > 0) {
        buf[n] = '\0';
        return env->NewStringUTF(buf);
    }
    return env->NewStringUTF("");
}

extern "C" JNIEXPORT void JNICALL
Java_com_hitmanemu_core_ContainerLauncher_nativeKillAll(JNIEnv*, jobject) {
    if (g_wine_pid > 0) {
        kill(-g_wine_pid, SIGKILL);
        kill(g_wine_pid, SIGKILL);
        waitpid(g_wine_pid, nullptr, WNOHANG);
        g_wine_pid = -1;
    }
    if (g_pulse_pid > 0) {
        kill(g_pulse_pid, SIGKILL);
        waitpid(g_pulse_pid, nullptr, WNOHANG);
        g_pulse_pid = -1;
    }
    if (g_lorie_pid > 0) {
        kill(g_lorie_pid, SIGKILL);
        waitpid(g_lorie_pid, nullptr, WNOHANG);
        g_lorie_pid = -1;
    }
    if (g_log_pipe[0] >= 0) {
        close(g_log_pipe[0]);
        g_log_pipe[0] = -1;
    }
}
