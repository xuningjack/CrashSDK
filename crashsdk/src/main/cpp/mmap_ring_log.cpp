#include "mmap_ring_log.h"

#include <cstring>
#include <fcntl.h>
#include <mutex>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

namespace crashsdk {

namespace {
constexpr uint32_t kMagic = 0x43524C47; // "CRLG"
constexpr uint32_t kVersion = 1;

struct RingHeader {
    uint32_t magic;
    uint32_t version;
    uint32_t capacity;
    uint32_t write_pos;
    uint32_t wrapped;
    uint32_t reserved;
};

std::mutex g_mutex;
uint8_t* g_base = nullptr;
size_t g_total_size = 0;
int g_fd = -1;
} // namespace

bool MmapRingLog::init(const char* file_path, size_t capacity_bytes) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_base != nullptr) {
        return true;
    }
    if (file_path == nullptr || capacity_bytes < 4096) {
        return false;
    }

    size_t total = sizeof(RingHeader) + capacity_bytes;
    int fd = open(file_path, O_RDWR | O_CREAT, 0600);
    if (fd < 0) {
        return false;
    }

    struct stat st {};
    bool need_reset = true;
    if (fstat(fd, &st) == 0 && static_cast<size_t>(st.st_size) == total) {
        need_reset = false;
    } else {
        if (ftruncate(fd, static_cast<off_t>(total)) != 0) {
            close(fd);
            return false;
        }
    }

    void* ptr = mmap(nullptr, total, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (ptr == MAP_FAILED) {
        close(fd);
        return false;
    }

    g_fd = fd;
    g_base = static_cast<uint8_t*>(ptr);
    g_total_size = total;

    auto* hdr = reinterpret_cast<RingHeader*>(g_base);
    if (need_reset || hdr->magic != kMagic || hdr->version != kVersion || hdr->capacity != capacity_bytes) {
        hdr->magic = kMagic;
        hdr->version = kVersion;
        hdr->capacity = static_cast<uint32_t>(capacity_bytes);
        hdr->write_pos = 0;
        hdr->wrapped = 0;
        hdr->reserved = 0;
        std::memset(g_base + sizeof(RingHeader), 0, capacity_bytes);
    }
    return true;
}

void MmapRingLog::append(const char* line, size_t len) {
    if (line == nullptr || len == 0) return;
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_base == nullptr) return;

    auto* hdr = reinterpret_cast<RingHeader*>(g_base);
    uint8_t* data = g_base + sizeof(RingHeader);
    const uint32_t cap = hdr->capacity;
    if (cap == 0) return;

    // 单条超出容量则截断保留尾部
    if (len >= cap) {
        line += (len - cap + 1);
        len = cap - 1;
    }

    uint32_t pos = hdr->write_pos % cap;
    size_t first = cap - pos;
    if (len <= first) {
        std::memcpy(data + pos, line, len);
        pos += static_cast<uint32_t>(len);
        if (pos >= cap) {
            pos = 0;
            hdr->wrapped = 1;
        }
    } else {
        std::memcpy(data + pos, line, first);
        size_t remain = len - first;
        std::memcpy(data, line + first, remain);
        pos = static_cast<uint32_t>(remain);
        hdr->wrapped = 1;
    }
    hdr->write_pos = pos;
}

std::string MmapRingLog::readAll() {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_base == nullptr) return "";

    const auto* hdr = reinterpret_cast<const RingHeader*>(g_base);
    const char* data = reinterpret_cast<const char*>(g_base + sizeof(RingHeader));
    const uint32_t cap = hdr->capacity;
    const uint32_t pos = hdr->write_pos % cap;

    std::string out;
    if (hdr->wrapped != 0) {
        out.reserve(cap);
        out.append(data + pos, cap - pos);
        out.append(data, pos);
    } else {
        out.reserve(pos);
        out.append(data, pos);
    }
    return out;
}

void MmapRingLog::clear() {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_base == nullptr) return;
    auto* hdr = reinterpret_cast<RingHeader*>(g_base);
    hdr->write_pos = 0;
    hdr->wrapped = 0;
    std::memset(g_base + sizeof(RingHeader), 0, hdr->capacity);
}

} // namespace crashsdk
