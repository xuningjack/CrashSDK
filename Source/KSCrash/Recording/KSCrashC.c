#include "KSCrashC.h"

#include "KSCrashCachedData.h"
#include "KSCrashReport.h"
#include "KSCrashReportFixer.h"
#include "KSCrashReportStore.h"
#include "KSCrashMonitor_Deadlock.h"
#include "KSCrashMonitor_User.h"
#include "KSFileUtils.h"
#include "KSObjC.h"
#include "KSString.h"
#include "KSCrashMonitor_System.h"
#include "KSCrashMonitor_Zombie.h"
#include "KSCrashMonitor_AppState.h"
#include "KSCrashMonitorContext.h"
#include "KSSystemCapabilities.h"

//#define KSLogger_LocalLevel TRACE
#include "KSLogger.h"

#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>


// ============================================================================
#pragma mark - Globals -
// ============================================================================

/**
 * CrashSDK是否被初始化，true被初始化
 * True if KSCrash has been installed.
 */
static volatile bool crash_installed = 0;

static bool g_shouldAddConsoleLogToReport = false;
static bool g_shouldPrintPreviousLog = false;
char g_consoleLogPath[KSFU_MAX_PATH_LENGTH];
static KSCrashMonitorType g_monitoring = KSCrashMonitorTypeProductionSafeMinimal;
static char g_lastCrashReportFilePath[KSFU_MAX_PATH_LENGTH];


// ============================================================================
#pragma mark - Utility -
// ============================================================================

static void printPreviousLog(const char *filePath) {
    char *data;
    int length;
    if (ksfu_readEntireFile(filePath, &data, &length, 0)) {
        printf("\nvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvv Previous Log vvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvvv\n\n");
        printf("%s\n", data);
        printf("^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^\n\n");
        fflush(stdout);
    }
}


// ============================================================================
#pragma mark - Callbacks -
// ============================================================================

/**
 * 当发生native异常时触发
 * Called when a crash occurs.
 * This function gets passed as a callback to a crash handler.
 */
static void onCrash(struct KSCrash_MonitorContext *monitorContext) {
    KSLOG_DEBUG("Updating application state to note crash.");
    kscrashstate_notifyAppCrash();

    monitorContext->consoleLogPath = g_shouldAddConsoleLogToReport ? g_consoleLogPath : NULL;

    if (monitorContext->crashedDuringCrashHandling) {
        kscrashreport_writeRecrashReport(monitorContext, g_lastCrashReportFilePath);
    } else {
        char crashReportFilePath[KSFU_MAX_PATH_LENGTH];
        kscrs_getNextCrashReportPath(crashReportFilePath);
        strncpy(g_lastCrashReportFilePath, crashReportFilePath, sizeof(g_lastCrashReportFilePath));
        kscrashreport_writeStandardReport(monitorContext, crashReportFilePath);
    }
}


// ============================================================================
#pragma mark - API -
// ============================================================================

/**
 * 初始化CrashSDK
 * @param appName apk的名称
 * @param installPath 日志保存的路径
 * @return
 */
KSCrashMonitorType kscrash_install(const char *appName, const char *const installPath) {
    KSLOG_DEBUG("Installing crash reporter.");

    if (crash_installed) {
        KSLOG_DEBUG("Crash reporter already installed.");
        return g_monitoring;
    }
    crash_installed = 1;

    char path[KSFU_MAX_PATH_LENGTH];
    snprintf(path, sizeof(path), "%s/Reports", installPath);   //设置crash日志文件的保存路径为包名/cache/KSCrash/Reports
    ksfu_makePath(path);  //创建文件目录
    kscrash_initialize(appName, path);

    snprintf(path, sizeof(path), "%s/Data", installPath);
    ksfu_makePath(path);
    snprintf(path, sizeof(path), "%s/Data/CrashState.json", installPath);
    kscrashstate_initialize(path);

    snprintf(g_consoleLogPath, sizeof(g_consoleLogPath), "%s/Data/ConsoleLog.txt", installPath);
    if (g_shouldPrintPreviousLog) {
        printPreviousLog(g_consoleLogPath);
    }
    //设置native crash日志的路径
    kslog_setLogFilename(g_consoleLogPath, true);
    ksccd_init(60);
    //设置处理异常的回调
    kscm_setEventCallback(onCrash);

    //设置
    KSCrashMonitorType monitors = kscrash_setMonitoring(g_monitoring);
    KSLOG_DEBUG("Installation complete.");
    return monitors;
}

/**
 * 设置监控异常的类型
 * @param monitors
 * @return
 */
KSCrashMonitorType kscrash_setMonitoring(KSCrashMonitorType monitors) {
    g_monitoring = monitors;

    if (crash_installed) {
        kscm_setActiveMonitors(monitors);
        return kscm_getActiveMonitors();
    }
    // Return what we will be monitoring in future.
    return g_monitoring;
}

void kscrash_setUserInfoJSON(const char *const userInfoJSON) {
    kscrashreport_setUserInfoJSON(userInfoJSON);
}

void kscrash_setDeadlockWatchdogInterval(double deadlockWatchdogInterval) {
#if KSCRASH_HAS_OBJC
    kscm_setDeadlockHandlerWatchdogInterval(deadlockWatchdogInterval);
#endif
}

void kscrash_setIntrospectMemory(bool introspectMemory) {
    kscrashreport_setIntrospectMemory(introspectMemory);
}

void kscrash_setDoNotIntrospectClasses(const char **doNotIntrospectClasses, int length) {
    kscrashreport_setDoNotIntrospectClasses(doNotIntrospectClasses, length);
}

void kscrash_setCrashNotifyCallback(const KSReportWriteCallback onCrashNotify) {
    kscrashreport_setUserSectionWriteCallback(onCrashNotify);
}

void kscrash_setAddConsoleLogToReport(bool shouldAddConsoleLogToReport) {
    g_shouldAddConsoleLogToReport = shouldAddConsoleLogToReport;
}

void kscrash_setPrintPreviousLog(bool shouldPrintPreviousLog) {
    g_shouldPrintPreviousLog = shouldPrintPreviousLog;
}

void kscrash_setMaxReportCount(int maxReportCount) {
    kscrs_setMaxReportCount(maxReportCount);
}

/**
 * 上报错误日志
 * @param name
 * @param reason
 * @param language
 * @param lineOfCode
 * @param stackTrace
 * @param logAllThreads
 * @param terminateProgram
 */
void kscrash_reportUserException(const char *name,
                                 const char *reason,
                                 const char *language,
                                 const char *lineOfCode,
                                 const char *stackTrace,
                                 bool logAllThreads,
                                 bool terminateProgram) {
    kscm_reportUserException(name,
                             reason,
                             language,
                             lineOfCode,
                             stackTrace,
                             logAllThreads,
                             terminateProgram);
    if (g_shouldAddConsoleLogToReport) {
        kslog_clearLogFile();
    }
}

void kscrash_notifyAppActive(bool isActive) {
    kscrashstate_notifyAppActive(isActive);
}

void kscrash_notifyAppInForeground(bool isInForeground) {
    kscrashstate_notifyAppInForeground(isInForeground);
}

void kscrash_notifyAppTerminate(void) {
    kscrashstate_notifyAppTerminate();
}

void kscrash_notifyAppCrash(void) {
    kscrashstate_notifyAppCrash();
}

/**
 * 获取底层crash的数量
 * @return
 */
int kscrash_getReportCount() {
    return kscrs_getReportCount();
}

int kscrash_getReportIDs(int64_t *reportIDs, int count) {
    return kscrs_getReportIDs(reportIDs, count);
}

char *kscrash_readReport(int64_t reportID) {
    if (reportID <= 0) {
        KSLOG_ERROR("Report ID was %"
                            PRIx64, reportID);
        return NULL;
    }

    char *rawReport = kscrs_readReport(reportID);
    if (rawReport == NULL) {
        KSLOG_ERROR("Failed to load report ID %"
                            PRIx64, reportID);
        return NULL;
    }

    char *fixedReport = kscrf_fixupCrashReport(rawReport);
    if (fixedReport == NULL) {
        KSLOG_ERROR("Failed to fixup report ID %"
                            PRIx64, reportID);
    }

    free(rawReport);
    return fixedReport;
}

int64_t kscrash_addUserReport(const char *report, int reportLength) {
    return kscrs_addUserReport(report, reportLength);
}

/**
 * 删除所有的native日志
 */
void kscrash_deleteAllReports() {
    kscrs_deleteAllReports();
}
