// SPDX-License-Identifier: Apache-2.0
// Recovery-only entry point. No writable device is opened until after the
// physical prompt, unmount and a second check of the exact L01 disk layout.
#include "jdn_layout.h"
#include "edify/expr.h"
#include "edify/updater_runtime_interface.h"
#include "otautil/error_code.h"
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/blkpg.h>
#include <linux/fs.h>
#include <linux/input.h>
#include <poll.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/sysmacros.h>
#include <time.h>
#include <unistd.h>
#include <algorithm>
#include <chrono>
#include <fstream>
#include <set>
#include <sstream>
#include <vector>

namespace {
using namespace jdn;
using std::string;
constexpr char disk[] = "/dev/block/mmcblk0";
constexpr char byName[] = "/dev/block/bootdevice/by-name/";
struct Fd {
    explicit Fd(int value) : fd(value) {}
    Fd(const Fd&) = delete;
    Fd& operator=(const Fd&) = delete;
    ~Fd() {
        if (fd >= 0)
            close(fd);
    }
    int fd;
};
string node(unsigned n) { return string(disk) + "p" + std::to_string(n); }
string sys(unsigned n) { return "/sys/block/mmcblk0/mmcblk0p" + std::to_string(n) + "/"; }
bool l01() {
    std::ifstream in("/proc/app_info");
    string line;
    while (std::getline(in, line)) {
        auto sep = line.find(':');
        if (sep == string::npos)
            continue;
        std::istringstream key(line.substr(0, sep)), value(line.substr(sep + 1));
        string k, a, b, extra;
        if ((key >> k) && k == "huawei_fac_product_name")
            return (value >> a >> b) && a == "HUAWEI" && b == "JDN-L01" && !(value >> extra);
    }
    return false;
}
bool number(const string& path, uint64_t expected) {
    std::ifstream in(path);
    uint64_t value;
    return (in >> value) && value == expected;
}
bool live(Layout layout, bool linkMissing = false) {
    if (layout == Layout::Unknown || !number("/sys/block/mmcblk0/removable", 0) ||
        !number("/sys/block/mmcblk0/size", kSectors))
        return false;
    const auto& parts = layout == Layout::Stock ? kStock : kExpanded;
    for (const auto& r : parts) {
        const auto dir = sys(r.number), dev = node(r.number), link = string(byName) + r.name;
        std::ifstream ids(dir + "dev");
        unsigned maj, min;
        char colon;
        if (!(ids >> maj >> colon >> min) || colon != ':' || !number(dir + "start", r.start) ||
            !number(dir + "size", r.sectors))
            return false;
        struct stat st{};
        if (stat(dev.c_str(), &st) || !S_ISBLK(st.st_mode) || st.st_rdev != makedev(maj, min))
            return false;
        // BLKPG on 3.10 does not republish PARTNAME. Only fill a missing
        // symlink, never replace one pointing at an unexpected partition.
        if (linkMissing && lstat(link.c_str(), &st) && errno == ENOENT)
            (void)symlink(dev.c_str(), link.c_str());
        if (stat(link.c_str(), &st) || !S_ISBLK(st.st_mode) || st.st_rdev != makedev(maj, min))
            return false;
        Fd p(open(dev.c_str(), O_RDONLY | O_CLOEXEC));
        uint64_t bytes = 0;
        if (p.fd < 0 || ioctl(p.fd, BLKGETSIZE64, &bytes) || bytes != r.sectors * kSector)
            return false;
    }
    return true;
}

// Check the actual ZIP mapping, including cases where recovery closes its fd.
// Permit only the removable MMC device or recovery's sideload FUSE endpoint.
bool externalPackage(UpdaterInterface* u) {
    const auto ptr = reinterpret_cast<uintptr_t>(u->GetMappedPackageAddress());
    if (!ptr || !u->GetMappedPackageLength())
        return false;
    std::ifstream maps("/proc/self/maps");
    string line;
    while (std::getline(maps, line)) {
        unsigned long long lo, hi;
        unsigned maj, min;
        int pos = 0;
        if (sscanf(line.c_str(), "%llx-%llx %*s %*s %x:%x %*s %n", &lo, &hi, &maj, &min, &pos) !=
                4 ||
            ptr < lo || ptr >= hi || !pos || u->GetMappedPackageLength() > hi - ptr)
            continue;
        const string path = line.substr(pos);
        if (path == "/sideload/package.zip" && maj == 0)
            return true;
        char resolved[PATH_MAX];
        string device = "/sys/dev/block/" + std::to_string(maj) + ":" + std::to_string(min);
        if (!realpath(device.c_str(), resolved))
            return false;
        const string target(resolved);
        // Not the "removable" attribute: the MMC block driver never sets it, not even for
        // the microSD slot, and every install from the card would be refused.
        std::ifstream card("/sys/block/mmcblk1/device/type");
        string type;
        return (target.find("/block/mmcblk1/mmcblk1p") != string::npos ||
                target.substr(target.find_last_of('/') + 1) == "mmcblk1") &&
               (card >> type) && type == "SD";
    }
    return false;
}

enum class Key { Wait, Accept, Cancel };
Key press(const input_event& e) {
    if (e.type != EV_KEY || e.value != 1)
        return Key::Wait;
    if (e.code == KEY_VOLUMEDOWN)
        return Key::Cancel;
    return e.code == KEY_VOLUMEUP ? Key::Accept : Key::Wait;
}
bool confirm(UpdaterInterface* u) {
    std::vector<pollfd> inputs;
    DIR* dir = opendir("/dev/input");
    if (!dir)
        return false;
    while (auto entry = readdir(dir)) {
        if (strncmp(entry->d_name, "event", 5))
            continue;
        int fd = open((string("/dev/input/") + entry->d_name).c_str(),
                      O_RDONLY | O_NONBLOCK | O_CLOEXEC);
        if (fd < 0)
            continue;
        char name[128] = {};
        if (ioctl(fd, EVIOCGNAME(sizeof(name) - 1), name) > 0 &&
            (!strcmp(name, "gpio-keys") || !strcmp(name, "qpnp_pon")))
            inputs.push_back({fd, POLLIN, 0});
        else
            close(fd);
    }
    closedir(dir);
    if (inputs.empty())
        return false;
    u->UiPrint(
        "JDN-L01 first installation: grow system from 2.75 to 5 GiB.\n"
        "THIS ERASES ALL INTERNAL DATA, including photos and downloads.\n"
        "Back up first. Keep power connected. SD card is unchanged.\n"
        "Volume UP: erase data and repartition. Volume DOWN: cancel.\n"
        "No response within 60 seconds cancels installation.");
    u->WriteToCommandPipe("ui_print", true);
    // A key queued before the prompt (e.g. recovery navigation) is not consent.
    // Ignore repeats. Only a new physical press can start the migration.
    for (auto& f : inputs) {
        input_event stale{};
        while (read(f.fd, &stale, sizeof(stale)) == static_cast<ssize_t>(sizeof(stale))) {
        }
    }
    using namespace std::chrono;
    auto end = steady_clock::now() + seconds(60);
    Key result = Key::Wait;
    while (result == Key::Wait) {
        auto left = duration_cast<milliseconds>(end - steady_clock::now()).count();
        if (left <= 0)
            break;
        int ready = poll(inputs.data(), inputs.size(), static_cast<int>(left));
        if (ready < 0 && errno == EINTR)
            continue;
        if (ready <= 0)
            break;
        for (auto& f : inputs) {
            if (f.revents & (POLLERR | POLLNVAL | POLLHUP))
                result = Key::Cancel;
            if (!(f.revents & POLLIN))
                continue;
            input_event ev{};
            while (read(f.fd, &ev, sizeof(ev)) == static_cast<ssize_t>(sizeof(ev))) {
                Key key = press(ev);
                if (key != Key::Wait && result != Key::Cancel)
                    result = key;
            }
        }
    }
    for (auto& f : inputs) close(f.fd);
    return result == Key::Accept && steady_clock::now() < end;
}

// Check mountinfo device numbers so aliases and bind mounts cannot hide /data.
bool quiesce() {
    std::set<dev_t> ids;
    for (const auto& r : kStock) {
        struct stat st{};
        if (stat(node(r.number).c_str(), &st) || !S_ISBLK(st.st_mode))
            return false;
        ids.insert(st.st_rdev);
        DIR* holders = opendir((sys(r.number) + "holders").c_str());
        if (!holders)
            return false;
        bool busy = false;
        while (auto e = readdir(holders))
            if (e->d_name[0] != '.')
                busy = true;
        closedir(holders);
        if (busy)
            return false;
    }
    for (int pass = 0; pass < 2; ++pass) {
        std::ifstream mounts("/proc/self/mountinfo");
        string line;
        std::vector<string> targets;
        bool any = false;
        while (std::getline(mounts, line)) {
            std::istringstream fields(line);
            string id, parent, device, root, mount;
            unsigned maj, min;
            if (!(fields >> id >> parent >> device >> root >> mount) ||
                sscanf(device.c_str(), "%u:%u", &maj, &min) != 2)
                return false;
            any = true;
            if (ids.count(makedev(maj, min))) {
                if (mount == "/" || mount.find('\\') != string::npos)
                    return false;
                targets.push_back(mount);
            }
        }
        if (!any || !mounts.eof())
            return false;
        if (targets.empty())
            return true;
        if (pass)
            return false;
        sync();
        for (auto it = targets.rbegin(); it != targets.rend(); ++it)
            if (umount2(it->c_str(), 0) && errno != EINVAL)
                return false;
    }
    return false;
}
bool changePartition(int fd, const Region& r, int op) {
    blkpg_partition part{};
    part.pno = r.number;
    part.start = r.start * kSector;
    part.length = r.sectors * kSector;
    blkpg_ioctl_arg request{};
    request.op = op;
    request.datalen = sizeof(part);
    request.data = &part;
    return ioctl(fd, BLKPG, &request) == 0;
}
bool reload(int fd) {
    if (ioctl(fd, BLKRRPART, 0)) {
        // /cache often stays open for recovery logs. Touch only p24-p26.
        if (errno != EBUSY || !live(Layout::Stock))
            return false;
        for (int i = 2; i >= 0; --i)
            if (!changePartition(fd, kStock[i], BLKPG_DEL_PARTITION))
                return false;
        for (const auto& r : kExpanded)
            if (!changePartition(fd, r, BLKPG_ADD_PARTITION))
                return false;
    }
    for (int i = 0; i < 60; ++i) {
        if (live(Layout::Expanded, i >= 20))
            return true;
        usleep(100000);
    }
    return false;
}
// Do not format a second time on retry, even after an interrupted switch.
bool validData(bool extOnly) {
    Fd p(open(node(26).c_str(), O_RDONLY | O_CLOEXEC));
    uint8_t bytes[64];
    if (p.fd < 0 || pread64(p.fd, bytes, sizeof(bytes), 1024) != sizeof(bytes))
        return false;
    if (extOnly) {
        uint32_t count = 0, shift = 0;
        memcpy(&count, bytes + 4, sizeof(count));
        memcpy(&shift, bytes + 24, sizeof(shift));
        if (count != (kExpanded[2].sectors * kSector - 16384) / 4096 || shift != 2)
            return false;
    }
    return (bytes[56] == 0x53 && bytes[57] == 0xef) ||
           (!extOnly && !memcmp(bytes, "\x10\x20\xf5\xf2", 4));
}
enum class Action { Stop, Continue, Ask };
Action decide(Layout layout, bool full, bool retry, bool match, bool external, bool hasTool) {
    if (!match)
        return Action::Stop;
    if (layout == Layout::Expanded)
        return Action::Continue;
    if (layout == Layout::Stock && full && !retry && external && hasTool)
        return Action::Ask;
    return Action::Stop;
}
Value* Prepare(const char*, State* state, const std::vector<std::unique_ptr<Expr>>& argv) {
    std::vector<string> args;
    if (!ReadArgs(state, argv, &args) || args.size() != 1 ||
        (args[0] != "full" && args[0] != "incremental"))
        return ErrorAbort(state, kArgsParsingFailure, "Invalid layout request");
    auto* u = state->updater;
    if (!u || !u->GetRuntime() || u->GetRuntime()->IsSimulator() || !l01())
        return ErrorAbort(state, kVendorFailure,
                          "Automatic layout check requires a verified JDN-L01 recovery.");
    string err;
    Layout layout;
    {
        Fd fd(open(disk, O_RDONLY | O_CLOEXEC | O_NOFOLLOW));
        layout = Inspect(fd.fd, &err);
    }
    if (layout == Layout::Unknown || !live(layout))
        return ErrorAbort(state, kVendorFailure, "Unknown or stale JDN-L01 layout. No changes. %s",
                          err.c_str());
    const char* mkfs = nullptr;
    for (const char* path : {"/system/bin/mke2fs", "/sbin/mke2fs"})
        if (!access(path, X_OK)) {
            mkfs = path;
            break;
        }
    Action action = decide(layout, args[0] == "full", state->is_retry, true,
                           layout == Layout::Stock && externalPackage(u), mkfs != nullptr);
    if (action == Action::Continue) {
        if (!validData(false))
            return ErrorAbort(state, kVendorFailure,
                              "Expanded layout but no recognized data filesystem. Check /data in "
                              "recovery. No automatic wipe.");
        u->UiPrint("JDN-L01: 5 GiB system already present. Skipping migration.");
        return StringValue("ready");
    }
    if (action != Action::Ask)
        return ErrorAbort(state, kVendorFailure,
                          "Use a fresh full ZIP from the removable SD card or ADB sideload. "
                          "Recovery needs mke2fs. No changes.");
    if (!confirm(u))
        return ErrorAbort(state, kVendorFailure, "Cancelled. No partitions changed.");
    if (!externalPackage(u) || !quiesce() || !live(Layout::Stock) || access(mkfs, X_OK))
        return ErrorAbort(state, kVendorFailure,
                          "Close MTP and unmount system and data. No partitions changed.");
    Fd fd(open(disk, O_RDWR | O_CLOEXEC | O_NOFOLLOW));
    if (fd.fd < 0)
        return ErrorAbort(state, kVendorFailure, "Cannot open eMMC for the migration.");
    {
        Fd system(open(node(24).c_str(), O_RDONLY | O_EXCL | O_CLOEXEC));
        Fd config(open(node(25).c_str(), O_RDONLY | O_EXCL | O_CLOEXEC));
        Fd data(open(node(26).c_str(), O_RDONLY | O_EXCL | O_CLOEXEC));
        if (system.fd < 0 || config.fd < 0 || data.fd < 0)
            return ErrorAbort(state, kVendorFailure, "A partition is still busy. No changes.");
        u->UiPrint("Updating the JDN-L01 layout. Do not disconnect power.");
        if (!Migrate(fd.fd, &err))
            return ErrorAbort(state, kVendorFailure,
                              "Migration stopped: %s. Stay in recovery and check both GPT copies.",
                              err.c_str());
    }
    if (!reload(fd.fd) || Inspect(fd.fd, &err) != Layout::Expanded || !live(Layout::Expanded))
        return ErrorAbort(state, kVendorFailure,
                          "GPT changed. Reboot to recovery, verify the layout and format data "
                          "before reinstalling. Do not boot Android.");
    // Only the confirmed transition can format p26. Leave room for TWRP's
    // 16 KiB footer and avoid a permanent formattable flag in the ROM fstab.
    // A newer e2fsprogs can enable metadata_csum_seed and orphan_file
    // by default. Use a fixed feature list supported by Huawei's 3.10.
    const auto blocks = (kExpanded[2].sectors * kSector - 16384) / 4096;
    if (!quiesce() || !live(Layout::Expanded) ||
        u->GetRuntime()->RunProgram(
            {mkfs, "-t", "ext4", "-b", "4096", "-m", "0", "-F", "-O",
             "none,has_journal,ext_attr,resize_inode,dir_index,filetype,extent,"
             "sparse_super,large_file,huge_file,uninit_bg,dir_nlink,extra_isize",
             node(26), std::to_string(blocks)},
            false) != 0 ||
        !validData(true))
        return ErrorAbort(state, kVendorFailure,
                          "New GPT installed. Check the layout and use recovery Format Data before "
                          "reinstalling.");
    u->UiPrint("JDN-L01: new 5 GiB system and empty ext4 data. Installing Android.");
    return StringValue("ready");
}
}  // namespace
void RegisterJdnLayout() { RegisterFunction("hwjdn.prepare_layout", Prepare); }
