// GyroPhone motion decoder: header-only C++20, no dependencies, no sockets, no allocation.
//
// GyroPhone's companion serves the phone's raw gyro and accelerometer, and its buttons and sticks, on UDP 127.0.0.1:26760 with the cemuhook
// ("DSU") protocol. Send make_subscribe() from a UDP socket now and once a second, and pass every datagram that
// arrives to decode(). Format: docs/spec/pc-motion-server.md. Example: capture.cpp.
//
// decode() undoes DSU's signs, so a Sample is in the phone's own frame as the player holds it, right-handed:
//   x right, y out of the screen (up when it lies flat), z toward the player.
//   gyro: deg/s, right-hand rule. accel: g, gravity included, +1 on y lying flat and still.
#pragma once

#include <array>
#include <bit>
#include <cstddef>
#include <cstdint>
#include <optional>
#include <span>

namespace gp_motion {

inline constexpr std::uint16_t kPort = 26760;  // on 127.0.0.1
inline constexpr std::uint16_t kProtocolVersion = 1001;
inline constexpr std::uint32_t kMsgData = 0x100002;
inline constexpr std::size_t kDataSize = 100;
inline constexpr std::size_t kSubscribeSize = 28;
// Ask again this often; the companion forgets a client that has been silent for 5 s.
inline constexpr std::uint32_t kResubscribeMs = 1000;

struct Vec3 {
    float x = 0, y = 0, z = 0;
};

// DualShock names. Everything at rest unless the phone's workspace has "Controls for games" on.
enum Button : std::uint32_t {
    kL2 = 1u << 0, kR2 = 1u << 1, kL1 = 1u << 2, kR1 = 1u << 3,
    kTriangle = 1u << 4, kCircle = 1u << 5, kCross = 1u << 6, kSquare = 1u << 7,
    kShare = 1u << 8, kL3 = 1u << 9, kR3 = 1u << 10, kOptions = 1u << 11,
    kUp = 1u << 12, kRight = 1u << 13, kDown = 1u << 14, kLeft = 1u << 15,
    kPs = 1u << 16, kTouchpad = 1u << 17,
};

struct Controls {
    std::uint32_t buttons = 0;       // Button bits; kL2 and kR2 as soon as the trigger leaves 0
    float left_x = 0, left_y = 0;    // -1..1, right and up positive
    float right_x = 0, right_y = 0;
    float l2 = 0, r2 = 0;            // 0..1
    constexpr bool held(Button b) const { return (buttons & b) != 0; }
};

struct Sample {
    std::uint32_t server_id = 0;  // new each time the companion's input program starts: reset your state
    std::uint32_t sequence = 0;   // +1 per packet sent to you, wraps; the first packet repeats the last known reading
    std::uint64_t time_us = 0;    // from the phone's sensor timestamps; starts near 0; use differences only
    Vec3 gyro;                    // deg/s: x pitch, y yaw, z roll
    Vec3 accel;                   // g
    Controls controls;            // as they are now; a change comes at once, with the time_us of the sample before
};

namespace detail {

constexpr std::uint32_t load32(std::span<const std::uint8_t> b, std::size_t o) {
    return std::uint32_t{b[o]} | std::uint32_t{b[o + 1]} << 8 | std::uint32_t{b[o + 2]} << 16 |
           std::uint32_t{b[o + 3]} << 24;
}

constexpr std::uint16_t load16(std::span<const std::uint8_t> b, std::size_t o) {
    return static_cast<std::uint16_t>(b[o] | b[o + 1] << 8);
}

constexpr float load_float(std::span<const std::uint8_t> b, std::size_t o) {
    return std::bit_cast<float>(load32(b, o));
}

// -0.0f would be harmless, but a still phone should read as plain zeros.
constexpr float negated(float v) { return v == 0.0f ? 0.0f : -v; }

// 128 is the centre; both ends reach a full 1.
constexpr float stick(std::uint8_t v) {
    const float f = (static_cast<float>(v) - 128.0f) / 127.0f;
    return f < -1.0f ? -1.0f : f;
}

inline constexpr std::array<std::uint32_t, 256> kCrcTable = [] {
    std::array<std::uint32_t, 256> t{};
    for (std::uint32_t i = 0; i < 256; ++i) {
        std::uint32_t c = i;
        for (int k = 0; k < 8; ++k) c = c & 1 ? 0xEDB88320u ^ (c >> 1) : c >> 1;
        t[i] = c;
    }
    return t;
}();

// CRC-32 (IEEE, as zlib's) of the packet with its own CRC field (bytes 8..11) read as zero.
constexpr std::uint32_t packet_crc(std::span<const std::uint8_t> b) {
    std::uint32_t c = 0xFFFFFFFFu;
    for (std::size_t i = 0; i < b.size(); ++i) {
        const std::uint8_t v = i >= 8 && i < 12 ? std::uint8_t{0} : b[i];
        c = kCrcTable[(c ^ v) & 0xFF] ^ (c >> 8);
    }
    return ~c;
}

}  // namespace detail

// The packet that asks for motion. client_id is any number of yours.
constexpr std::array<std::uint8_t, kSubscribeSize> make_subscribe(std::uint32_t client_id) {
    std::array<std::uint8_t, kSubscribeSize> b{};
    const auto put = [&b](std::size_t o, std::uint32_t v, std::size_t n) {
        for (std::size_t i = 0; i < n; ++i) b[o + i] = static_cast<std::uint8_t>(v >> (8 * i));
    };
    b[0] = 'D'; b[1] = 'S'; b[2] = 'U'; b[3] = 'C';
    put(4, kProtocolVersion, 2);
    put(6, kSubscribeSize - 16, 2);
    put(12, client_id, 4);
    put(16, kMsgData, 4);
    // Bytes 20..27 stay zero: every controller the server has.
    put(8, detail::packet_crc(b), 4);
    return b;
}

// One datagram to a sample; nullopt when it is not a valid motion packet of a connected controller in slot 0.
constexpr std::optional<Sample> decode(std::span<const std::uint8_t> b) {
    using namespace detail;
    if (b.size() != kDataSize || b[0] != 'D' || b[1] != 'S' || b[2] != 'U' || b[3] != 'S') return std::nullopt;
    if (load16(b, 4) != kProtocolVersion || load16(b, 6) != kDataSize - 16 || load32(b, 16) != kMsgData)
        return std::nullopt;
    if (b[20] != 0 || b[31] != 1 || load32(b, 8) != packet_crc(b)) return std::nullopt;
    Sample s;
    s.server_id = load32(b, 12);
    s.sequence = load32(b, 32);
    s.time_us = std::uint64_t{load32(b, 68)} | std::uint64_t{load32(b, 72)} << 32;
    s.accel = {negated(load_float(b, 76)), negated(load_float(b, 80)), negated(load_float(b, 84))};
    s.gyro = {load_float(b, 88), negated(load_float(b, 92)), negated(load_float(b, 96))};
    s.controls.buttons = std::uint32_t{b[37]} | std::uint32_t{b[36]} << 8 | (b[38] ? kPs : 0u) | (b[39] ? kTouchpad : 0u);
    s.controls.left_x = stick(b[40]);
    s.controls.left_y = stick(b[41]);
    s.controls.right_x = stick(b[42]);
    s.controls.right_y = stick(b[43]);
    s.controls.r2 = static_cast<float>(b[54]) / 255.0f;
    s.controls.l2 = static_cast<float>(b[55]) / 255.0f;
    return s;
}

}  // namespace gp_motion
