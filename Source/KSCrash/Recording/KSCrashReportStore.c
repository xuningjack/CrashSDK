#include "KSCrashReportStore.h"
#include "KSLogger.h"
#include "KSFileUtils.h"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <inttypes.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>


/**
 * 最多日志的数量
 */
static int g_maxReportCount = 5;
// Have to use max 32-bit atomics because of MIPS.
static _Atomic(uint32_t) g_nextUniqueIDLow;
static int64_t g_nextUniqueIDHigh;

/** 应用名称 */
static const char* g_appName;
/**底层Crash的存储路径*/
static const char* g_reportsPath;

static pthread_mutex_t g_mutex = PTHREAD_MUTEX_INITIALIZER;

static int compareInt64(const void* a, const void* b) {
    int64_t diff = *(int64_t*)a - *(int64_t*)b;
    if(diff < 0) {
        return -1;
    }else if(diff > 0) {
        return 1;
    }
    return 0;
}

static inline int64_t getNextUniqueID() {
    return g_nextUniqueIDHigh + g_nextUniqueIDLow++;
}

/**
 * 读取底层Crash的日志到字符串中
 * @param id
 * @param pathBuffer
 */
static void getCrashReportPathByID(int64_t id, char* pathBuffer) {
    snprintf(pathBuffer, KSCRS_MAX_PATH_LENGTH, "%s/%s-report-%016llx.json",
             g_reportsPath, g_appName, id);
}

/**
 * 获取日志文件对应的report id
 * @param filename 日志名称
 * @return
 */
static int64_t getReportIDFromFilename(const char* filename) {
    char scanFormat[100];
    sprintf(scanFormat, "%s-report-%%" PRIx64 ".json", g_appName);   //设置最终的日志名称
    
    int64_t reportID = 0;
    sscanf(filename, scanFormat, &reportID);   //从一个字符串中读进与指定格式相符的数据
    return reportID;
}

/**
 * 删除指定id的日志文件
 * @param id
 */
static void deleteReportWithID(int64_t id) {
    char path[KSCRS_MAX_PATH_LENGTH];
    getCrashReportPathByID(id, path);
    ksfu_removeFile(path, true);
}

/**
 * 获取底层crash的数量
 * @return
 */
static int getReportCount() {
    int count = 0;
    DIR* dir = opendir(g_reportsPath);
    if(dir == NULL) {
        KSLOG_ERROR("Could not open directory %s", g_reportsPath);
        goto done;
    }
    struct dirent* ent;
    while((ent = readdir(dir)) != NULL) {
        if(getReportIDFromFilename(ent->d_name) > 0) {
            count++;
        }
    }

done:  //关闭文件，返回crash日志的数量
    if(dir != NULL) {
        closedir(dir);
    }
    return count;
}

/**
 * 获取日志的id列表
 * @param reportIDs
 * @param count
 * @return
 */
static int getReportIDs(int64_t* reportIDs, int count) {
    int index = 0;
    DIR* dir = opendir(g_reportsPath);
    if(dir == NULL) {
        KSLOG_ERROR("Could not open directory %s", g_reportsPath);
        goto done;
    }

    struct dirent* ent;   //头文件
    while((ent = readdir(dir)) != NULL && index < count) {
        int64_t reportID = getReportIDFromFilename(ent->d_name);
        if(reportID > 0) {
            reportIDs[index++] = reportID;
        }
    }

    qsort(reportIDs, (unsigned)count, sizeof(reportIDs[0]), compareInt64);

done:
    if(dir != NULL) {
        closedir(dir);
    }
    return index;
}

/**
 * 删除日志
 */
static void pruneReports() {
    int reportCount = getReportCount();
    if(reportCount > g_maxReportCount) {
        int64_t reportIDs[reportCount];
        reportCount = getReportIDs(reportIDs, reportCount);
        
        for(int i = 0; i < reportCount - g_maxReportCount; i++) {
            deleteReportWithID(reportIDs[i]);
        }
    }
}

/**
 * 初始化reportid
 */
static void initializeIDs() {
    time_t rawTime;
    time(&rawTime);
    struct tm time;
    gmtime_r(&rawTime, &time);
    int64_t baseID = (int64_t)time.tm_sec
                   + (int64_t)time.tm_min * 61
                   + (int64_t)time.tm_hour * 61 * 60
                   + (int64_t)time.tm_yday * 61 * 60 * 24
                   + (int64_t)time.tm_year * 61 * 60 * 24 * 366;
    baseID <<= 23;

    g_nextUniqueIDHigh = baseID & ~0xffffffff;
    g_nextUniqueIDLow = (uint32_t)(baseID & 0xffffffff);
}


// Public API

/**
 * Crash初始化
 * @param appName 应用名称
 * @param reportsPath crash日志的保存路径
 */
void kscrash_initialize(const char *appName, const char *reportsPath) {
    pthread_mutex_lock(&g_mutex);   //线程上锁
    g_appName = strdup(appName);    //复制应用名称
    g_reportsPath = strdup(reportsPath);   //复制crash日志的保存路径
    ksfu_makePath(reportsPath);   //创建文件目录
    pruneReports();     //todo 删除日志
    initializeIDs();    //初始化reportid
    pthread_mutex_unlock(&g_mutex);   //线程释放锁
}

void kscrs_getNextCrashReportPath(char* crashReportPathBuffer) {
    getCrashReportPathByID(getNextUniqueID(), crashReportPathBuffer);
}

/**
 * 获取底层crash的数量
 * @return
 */
int kscrs_getReportCount() {
    pthread_mutex_lock(&g_mutex);
    int count = getReportCount();
    pthread_mutex_unlock(&g_mutex);
    return count;
}

int kscrs_getReportIDs(int64_t* reportIDs, int count) {
    pthread_mutex_lock(&g_mutex);
    count = getReportIDs(reportIDs, count);
    pthread_mutex_unlock(&g_mutex);
    return count;
}

/**
 * 读取native的异常日志
 * @param reportID
 * @return
 */
char* kscrs_readReport(int64_t reportID) {
    pthread_mutex_lock(&g_mutex);
    char path[KSCRS_MAX_PATH_LENGTH];
    getCrashReportPathByID(reportID, path);
    char* result;
    ksfu_readEntireFile(path, &result, NULL, 2000000);
    pthread_mutex_unlock(&g_mutex);
    return result;
}

int64_t kscrs_addUserReport(const char* report, int reportLength) {
    pthread_mutex_lock(&g_mutex);
    int64_t currentID = getNextUniqueID();
    char crashReportPath[KSCRS_MAX_PATH_LENGTH];
    getCrashReportPathByID(currentID, crashReportPath);

    int fd = open(crashReportPath, O_WRONLY | O_CREAT, 0644);
    if(fd < 0) {
        KSLOG_ERROR("Could not open file %s: %s", crashReportPath, strerror(errno));
        goto done;
    }

    int bytesWritten = (int)write(fd, report, (unsigned)reportLength);
    if(bytesWritten < 0) {
        KSLOG_ERROR("Could not write to file %s: %s", crashReportPath, strerror(errno));
        goto done;
    } else if(bytesWritten < reportLength) {
        KSLOG_ERROR("Expected to write %d bytes to file %s, but only wrote %d", crashReportPath, reportLength, bytesWritten);
    }

done:
    if(fd >= 0) {
        close(fd);
    }
    pthread_mutex_unlock(&g_mutex);

    return currentID;
}

/**
 * 删除所有的native日志
 */
void kscrs_deleteAllReports() {
    pthread_mutex_lock(&g_mutex);
    ksfu_deleteContentsOfPath(g_reportsPath);
    pthread_mutex_unlock(&g_mutex);
}

void kscrs_setMaxReportCount(int maxReportCount) {
    g_maxReportCount = maxReportCount;
}
