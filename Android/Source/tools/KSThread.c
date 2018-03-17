#include "KSThread.h"
#include "KSLogger.h"
#include <pthread.h>


KSThread ksthread_self() {
    return (KSThread) pthread_self();
}

bool ksthread_getThreadName(const KSThread thread, char *const buffer, int bufLength) {
    return NULL;
}

bool ksthread_getQueueName(const KSThread thread, char *const buffer, int bufLength) {
    return NULL;
}
