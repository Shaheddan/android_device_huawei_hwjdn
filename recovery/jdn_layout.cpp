// SPDX-License-Identifier: Apache-2.0
// JDN-L01 only. Huawei reserves 32 sectors for each GPT array, but uses just
// 28 entries (7 sectors). Never relocate or overwrite the 25 padding sectors.
#include "jdn_layout.h"
#include <errno.h>
#include <linux/fs.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <unistd.h>
#include <array>
#include <vector>

namespace jdn {
namespace {
constexpr uint64_t kLast = kSectors - 1;
constexpr uint64_t kBackup = kSectors - 33;
constexpr size_t kConfigBytes = 1024 * kSector;
using Header = std::array<uint8_t, 512>;
using Entries = std::array<uint8_t, 28 * 128>;
struct Table {
    Header primary, backup;
    Entries entries;
};

bool Fail(std::string* err, const std::string& msg) {
    *err = msg;
    return false;
}
uint32_t Crc(const uint8_t* b, size_t n) {
    uint32_t v = ~0U;
    while (n--) {
        v ^= *b++;
        for (int i = 0; i < 8; ++i) v = (v >> 1) ^ ((v & 1) ? 0xedb88320U : 0U);
    }
    return ~v;
}
uint64_t Get(const uint8_t* p, int n = 8) {
    uint64_t v = 0;
    while (n) v = (v << 8) | p[--n];
    return v;
}
void Set(uint8_t* p, uint64_t v, int n = 8) {
    for (int i = 0; i < n; ++i) {
        p[i] = v & 255;
        v >>= 8;
    }
}
bool Transfer(int fd, uint64_t lba, uint8_t* buf, size_t count, bool write, std::string* err) {
    const uint64_t start = lba * kSector;
    size_t done = 0;
    while (done < count) {
        ssize_t n = write ? pwrite64(fd, buf + done, count - done, start + done)
                          : pread64(fd, buf + done, count - done, start + done);
        if (n < 0 && errno == EINTR)
            continue;
        if (n <= 0)
            return Fail(err, std::string(write ? "write" : "read") + " at sector " +
                                 std::to_string(lba) + " failed");
        done += n;
    }
    return true;
}
bool Flush(int fd, std::string* err) {
    int r;
    do {
        r = fsync(fd);
    } while (r < 0 && errno == EINTR);
    return r == 0 || Fail(err, "eMMC flush failed");
}
bool ValidHeader(Header h, bool backup, uint32_t arrayCrc) {
    auto p = h.data();
    uint32_t old = Get(p + 16, 4);
    Set(p + 16, 0, 4);
    return !memcmp(p, "EFI PART", 8) && Get(p + 8, 4) == 65536 && Get(p + 12, 4) == 92 &&
           Get(p + 20, 4) == 0 && old == Crc(p, 92) && Get(p + 24) == (backup ? kLast : 1) &&
           Get(p + 32) == (backup ? 1 : kLast) && Get(p + 40) == 34 && Get(p + 48) == kBackup - 1 &&
           Get(p + 72) == (backup ? kBackup : 2) && Get(p + 80, 4) == 28 && Get(p + 84, 4) == 128 &&
           Get(p + 88, 4) == arrayCrc;
}
bool Read(int fd, Table* t, std::string* err) {
    struct stat st{};
    if (fstat(fd, &st))
        return Fail(err, "Cannot stat disk");
    uint64_t bytes = 0;
    int block = 0;
#ifdef JDN_FILE_TEST
    if (!S_ISREG(st.st_mode))
        return Fail(err, "Tests require a regular file");
    bytes = st.st_size;
    block = 512;
#else
    if (!S_ISBLK(st.st_mode) || ioctl(fd, BLKSSZGET, &block) || ioctl(fd, BLKGETSIZE64, &bytes))
        return Fail(err, "Cannot identify eMMC");
#endif
    if (block != 512 || bytes != kSectors * kSector)
        return Fail(err, "Unknown disk geometry");
    Entries other;
    if (!Transfer(fd, 1, t->primary.data(), 512, false, err) ||
        !Transfer(fd, kLast, t->backup.data(), 512, false, err) ||
        !Transfer(fd, 2, t->entries.data(), t->entries.size(), false, err) ||
        !Transfer(fd, kBackup, other.data(), other.size(), false, err))
        return false;
    const auto crc = Crc(other.data(), other.size());
    const uint8_t zero[16] = {};
    if (other != t->entries || !ValidHeader(t->primary, false, crc) ||
        !ValidHeader(t->backup, true, crc) || !memcmp(t->primary.data() + 56, zero, 16) ||
        memcmp(t->primary.data() + 56, t->backup.data() + 56, 16))
        return Fail(err, "GPT copies disagree or failed geometry/CRC checks");
    return true;
}
Layout Identify(const Entries& raw, std::string* err) {
    // Match all 26 partition names, start/end LBAs, types and attributes from
    // the verified L01 capture. Do not embed any per-unit partition GUIDs.
    Entries shape = raw;
    const uint8_t zero[16] = {};
    for (int i = 0; i < 26; ++i) {
        const auto id = raw.data() + 128 * i + 16;
        if (!memcmp(id, zero, 16)) {
            *err = "Missing partition GUID";
            return Layout::Unknown;
        }
        for (int j = 0; j < i; ++j)
            if (!memcmp(id, raw.data() + 128 * j + 16, 16)) {
                *err = "Duplicate partition GUID";
                return Layout::Unknown;
            }
        memset(shape.data() + 128 * i + 16, 0, 16);
    }
    auto crc = Crc(shape.data(), shape.size());
    const auto layout = crc == 0xcf86cca8U   ? Layout::Stock
                        : crc == 0xc4aad314U ? Layout::Expanded
                                             : Layout::Unknown;
    if (layout == Layout::Unknown) {
        *err = "Unrecognized JDN partition map";
        return layout;
    }
    uint64_t next = 34;
    for (int i = 0; i < 26; ++i) {
        auto p = raw.data() + 128 * i;
        uint64_t first = Get(p + 32), last = Get(p + 40);
        if (first < next || last < first || last >= kBackup) {
            *err = "Invalid partition extent";
            return Layout::Unknown;
        }
        next = last + 1;
        if (i < 23)
            continue;
        auto& expected = (layout == Layout::Stock ? kStock : kExpanded)[i - 23];
        if (first != expected.start || next != first + expected.sectors) {
            *err = "Unexpected partition extent";
            return Layout::Unknown;
        }
        for (size_t j = 0; j <= strlen(expected.name); ++j) {
            if (Get(p + 56 + 2 * j, 2) != static_cast<uint8_t>(expected.name[j])) {
                *err = "Unexpected partition name";
                return Layout::Unknown;
            }
        }
    }
    for (size_t i = 26 * 128; i < raw.size(); ++i)
        if (raw[i]) {
            *err = "Additional GPT entries";
            return Layout::Unknown;
        }
    return layout;
}
bool CommitCopy(int fd, bool backup, Header& h, Entries& e, std::string* err) {
    const auto arrayLba = backup ? kBackup : 2;
    const auto headerLba = backup ? kLast : 1;
    Set(h.data() + 88, Crc(e.data(), e.size()), 4);
    Set(h.data() + 16, 0, 4);
    Set(h.data() + 16, Crc(h.data(), 92), 4);
    Header check;
    Entries entries;
    if (!Transfer(fd, arrayLba, e.data(), e.size(), true, err) || !Flush(fd, err) ||
        !Transfer(fd, headerLba, h.data(), h.size(), true, err) || !Flush(fd, err) ||
        !Transfer(fd, arrayLba, entries.data(), entries.size(), false, err) ||
        !Transfer(fd, headerLba, check.data(), check.size(), false, err))
        return false;
    return (e == entries && h == check) || Fail(err, "GPT did not read back correctly");
}
}  // namespace
Layout Inspect(int fd, std::string* err) {
    Table t;
    return Read(fd, &t, err) ? Identify(t.entries, err) : Layout::Unknown;
}
bool Migrate(int fd, std::string* err) {
    Table t;
    if (!Read(fd, &t, err))
        return false;
    if (Identify(t.entries, err) != Layout::Stock)
        return Fail(err, "Expected stock JDN-L01 layout");
    for (const auto& r : kExpanded) {
        auto e = t.entries.data() + 128 * (r.number - 1);
        Set(e + 32, r.start);
        Set(e + 40, r.start + r.sectors - 1);
    }
    if (Identify(t.entries, err) != Layout::Expanded)
        return false;
    // The destination is inside old userdata. Copy the full opaque config first.
    // Never log its contents, regenerate it or clear its original location.
    std::vector<uint8_t> config(kConfigBytes), check(kConfigBytes);
    if (!Transfer(fd, kStock[1].start, config.data(), config.size(), false, err) ||
        !Transfer(fd, kExpanded[1].start, config.data(), config.size(), true, err) ||
        !Flush(fd, err) ||
        !Transfer(fd, kExpanded[1].start, check.data(), check.size(), false, err))
        return false;
    if (check != config)
        return Fail(err, "Config verification failed");
    if (!CommitCopy(fd, true, t.backup, t.entries, err) ||
        !CommitCopy(fd, false, t.primary, t.entries, err))
        return false;
    Table verified;
    if (!Read(fd, &verified, err))
        return false;
    return (t.entries == verified.entries && t.primary == verified.primary &&
            t.backup == verified.backup) ||
           Fail(err, "GPT final verification failed");
}
}  // namespace jdn
