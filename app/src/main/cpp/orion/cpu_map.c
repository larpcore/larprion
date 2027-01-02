#include "cpu_map.h"

#include <pthread.h>
#include <stdbool.h>
#include <stdlib.h>

#define BUCKETS 512

typedef struct Entry {
    AHardwareBuffer *buffer;
    void *address;      // where the buffer is mapped, NULL while it is not
    struct Entry *next;
} Entry;

static Entry *buckets[BUCKETS];
static pthread_mutex_t mutex;
static pthread_once_t once = PTHREAD_ONCE_INIT;

static void makeMutex(void) {
    pthread_mutexattr_t attributes;
    pthread_mutexattr_init(&attributes);
    pthread_mutexattr_settype(&attributes, PTHREAD_MUTEX_RECURSIVE);
    pthread_mutex_init(&mutex, &attributes);
    pthread_mutexattr_destroy(&attributes);
}

static void lockMap(void) {
    pthread_once(&once, makeMutex);
    pthread_mutex_lock(&mutex);
}

static Entry **slot(AHardwareBuffer *buffer) {
    return &buckets[((uintptr_t) buffer >> 4) % BUCKETS];
}

static Entry *find(AHardwareBuffer *buffer) {
    for (Entry *entry = *slot(buffer); entry != NULL; entry = entry->next)
        if (entry->buffer == buffer) return entry;
    return NULL;
}

void cpuMapRegister(AHardwareBuffer *buffer) {
    if (buffer == NULL) return;
    lockMap();
    if (find(buffer) == NULL) {
        Entry *entry = calloc(1, sizeof(Entry));
        if (entry != NULL) {
            entry->buffer = buffer;
            entry->next = *slot(buffer);
            *slot(buffer) = entry;
        }
    }
    pthread_mutex_unlock(&mutex);
}

void cpuMapUnregister(AHardwareBuffer *buffer) {
    lockMap();
    for (Entry **link = slot(buffer); *link != NULL; link = &(*link)->next) {
        Entry *entry = *link;
        if (entry->buffer != buffer) continue;
        if (entry->address != NULL) AHardwareBuffer_unlock(buffer, NULL);
        *link = entry->next;
        free(entry);
        break;
    }
    pthread_mutex_unlock(&mutex);
}

int cpuLock(AHardwareBuffer *buffer, uint64_t usage, void **address) {
    lockMap();
    Entry *entry = find(buffer);
    if (entry == NULL) {
        pthread_mutex_unlock(&mutex);
        return AHardwareBuffer_lock(buffer, usage, -1, NULL, address);
    }
    if (entry->address == NULL) {
        int result = AHardwareBuffer_lock(buffer, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, -1, NULL, &entry->address);
        if (result != 0) {
            entry->address = NULL;
            pthread_mutex_unlock(&mutex);
            return result;
        }
    }
    *address = entry->address;
    return 0;       // the lock stays held until cpuUnlock
}

void cpuUnlock(AHardwareBuffer *buffer) {
    lockMap();
    bool registered = find(buffer) != NULL;
    pthread_mutex_unlock(&mutex);
    if (registered)
        pthread_mutex_unlock(&mutex);       // the one that cpuLock kept
    else
        AHardwareBuffer_unlock(buffer, NULL);
}

void cpuFlush(AHardwareBuffer *buffer) {
    lockMap();
    Entry *entry = find(buffer);
    if (entry != NULL && entry->address != NULL) {
        AHardwareBuffer_unlock(buffer, NULL);
        entry->address = NULL;
    }
    pthread_mutex_unlock(&mutex);
}

int cpuFlushFence(AHardwareBuffer *buffer) {
    int fence = -1;
    lockMap();
    Entry *entry = find(buffer);
    if (entry != NULL && entry->address != NULL) {
        if (AHardwareBuffer_unlock(buffer, &fence) != 0)
            fence = -1;
        entry->address = NULL;
    }
    pthread_mutex_unlock(&mutex);
    return fence;
}
