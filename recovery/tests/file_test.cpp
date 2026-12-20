// SPDX-License-Identifier: Apache-2.0
#include <cassert>
#include <iostream>
#include "jdn_layout.h"
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#include <cerrno>
using namespace jdn;
class Fd {
   public:
    int fd;
    explicit Fd(int n) : fd(n) {}
    ~Fd() {
        if (fd >= 0)
            close(fd);
    }
};
static int failAt = 0, call = 0;
extern "C" ssize_t __real_pwrite64(int, const void*, size_t, off64_t);
extern "C" ssize_t __wrap_pwrite64(int fd, const void* p, size_t n, off64_t off) {
    // Even a buggy simulation cannot open an actual device for writing.
    struct stat s{};
    assert(!fstat(fd, &s) && S_ISREG(s.st_mode));
    if (++call == failAt) {
        errno = EIO;
        return -1;
    }
    assert((off == 13328384LL * 512 && n == 524288) ||
           ((off == 2LL * 512 || off == 30777311LL * 512) && n == 3584) ||
           ((off == 512 || off == 30777343LL * 512) && n == 512));
    return __real_pwrite64(fd, p, n, off);
}
int main(int argc, char** argv) {
    assert(argc == 4);
    Fd f(dup(atoi(argv[1])));
    struct stat status{};
    if (f.fd < 0 || fstat(f.fd, &status) || !S_ISREG(status.st_mode) || status.st_nlink != 0)
        return 2;
    std::string err;
    auto layout = Inspect(f.fd, &err);
    if (std::string(argv[2]) == "inspect") {
        std::cout << (layout == Layout::Stock      ? "stock"
                      : layout == Layout::Expanded ? "expanded"
                                                   : "unknown")
                  << "\n";
        return 0;
    }
    failAt = atoi(argv[3]);
    bool success = Migrate(f.fd, &err);
    if (success)
        assert(call == 5 && Inspect(f.fd, &err) == Layout::Expanded);
    std::cout << (success ? "migrated" : "refused") << " " << call << "\n";
}
