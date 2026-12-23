// Force-included into every hapsigner translation unit (-include), upstream relies on
// transitive includes of its OHOS toolchain.
#pragma once
#include <endian.h>
#include <limits.h>
#include <cstdint>
#ifdef __cplusplus
#include <vector>
#include <string>
#include <map>
#endif
#if defined(__ANDROID__)
#include <sys/user.h>
#endif
// bionic defines PAGE_SIZE as a macro, which breaks SignElf::PAGE_SIZE.
#undef PAGE_SIZE
