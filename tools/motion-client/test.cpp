// Tests gp_motion.hpp against the packets the companion's server writes (the same vectors are in
// companion/src/input/src/dsu.rs). Build and run: g++ -std=c++20 -Wall -Wextra -Werror test.cpp -o test && ./test
#include "gp_motion.hpp"

#include <cstdio>
#include <string_view>
#include <vector>

static constexpr std::string_view kData =
    "44535553e90354002b99887244332211020010000002020147500000000105012a0000000000000080808080000000000000"
    "0000000000000000000000000000000000007bf2052a01000000000080be000080bf0000003f000020410000a041000080bf";
static constexpr std::string_view kSubscribe = "44535543e9030c00af2066dc4b414550020010000000000000000000";

static std::vector<std::uint8_t> bytes(std::string_view hex) {
    const auto digit = [](char c) { return c <= '9' ? c - '0' : c - 'a' + 10; };
    std::vector<std::uint8_t> b;
    for (std::size_t i = 0; i + 1 < hex.size(); i += 2)
        b.push_back(static_cast<std::uint8_t>(digit(hex[i]) << 4 | digit(hex[i + 1])));
    return b;
}

static int failed = 0;
static void check(bool ok, const char* what) {
    if (!ok) ++failed, std::printf("FAILED: %s\n", what);
}

int main() {
    const auto ask = gp_motion::make_subscribe(0x5045414B);
    check(std::vector<std::uint8_t>(ask.begin(), ask.end()) == bytes(kSubscribe), "subscribe packet");

    auto b = bytes(kData);
    const auto s = gp_motion::decode(b);
    check(s.has_value(), "decodes");
    if (s) {
        check(s->server_id == 0x11223344 && s->sequence == 42 && s->time_us == 5'000'000'123, "header fields");
        // As the phone measured it: DSU's signs are undone.
        check(s->gyro.x == 10 && s->gyro.y == -20 && s->gyro.z == 1, "gyro");
        check(s->accel.x == 0.25f && s->accel.y == 1 && s->accel.z == -0.5f, "accel");
    }
    for (std::size_t i = 0; i < b.size(); ++i) {
        b[i] ^= 1;
        check(!gp_motion::decode(b), "a changed byte is refused");
        b[i] ^= 1;
    }
    for (std::size_t n = 0; n < b.size(); ++n)
        check(!gp_motion::decode(std::span(b).first(n)), "a short packet is refused");
    std::printf(failed ? "%d checks failed\n" : "All checks passed\n", failed);
    return failed != 0;
}
