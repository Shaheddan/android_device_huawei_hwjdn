// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <stdint.h>
#include <string>

namespace jdn {
enum class Layout { Unknown, Stock, Expanded };
struct Region {
    unsigned number;
    const char* name;
    uint64_t start, sectors;
};
constexpr uint64_t kSectors = 30777344;
constexpr uint64_t kSector = 512;
constexpr Region kStock[] = {{24, "system", 2842624, 5767168},
                             {25, "config", 8609792, 1024},
                             {26, "userdata", 8617984, 22159327}};
constexpr Region kExpanded[] = {{24, "system", 2842624, 10485760},
                                {25, "config", 13328384, 1024},
                                {26, "userdata", 13336576, 17440735}};
static_assert(kExpanded[0].start + kExpanded[0].sectors == kExpanded[1].start);
static_assert(kExpanded[1].start + kExpanded[1].sectors <= kExpanded[2].start);
static_assert(kExpanded[2].start + kExpanded[2].sectors == kSectors - 33);
static_assert(kExpanded[2].start % 8192 == 0);
Layout Inspect(int fd, std::string* err);
// Caller holds all three partitions exclusively and obtained fresh physical consent.
bool Migrate(int fd, std::string* err);
}  // namespace jdn
