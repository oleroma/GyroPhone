// Records GyroPhone's motion to a CSV, one move at a time, and shows how to use gp_motion.hpp with a plain socket.
//
//   Windows: cl /std:c++20 /EHsc /O2 capture.cpp ws2_32.lib
//   Linux:   g++ -std=c++20 -O2 capture.cpp -o capture
//   Run:     capture [out.csv] [port]
//
// The companion must run with the phone connected, its pad open, and "Motion for emulators" on in the workspace.
#include "gp_motion.hpp"

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <optional>

#ifdef _WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
using Socket = SOCKET;
#else
#include <arpa/inet.h>
#include <sys/select.h>
#include <sys/socket.h>
using Socket = int;
#endif

using Clock = std::chrono::steady_clock;
using std::chrono::milliseconds;

struct Link {
    Socket socket;
    sockaddr_in to{};
    Clock::time_point asked{};

    explicit Link(int port) : socket(::socket(AF_INET, SOCK_DGRAM, 0)) {
        to.sin_family = AF_INET;
        to.sin_port = htons(static_cast<unsigned short>(port));
        to.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    }

    // The next sample, or nothing after about 20 ms without one.
    std::optional<gp_motion::Sample> next() {
        const auto now = Clock::now();
        if (now - asked >= milliseconds(gp_motion::kResubscribeMs)) {
            static constexpr auto ask = gp_motion::make_subscribe(0x5045414B);
            sendto(socket, reinterpret_cast<const char*>(ask.data()), static_cast<int>(ask.size()), 0,
                   reinterpret_cast<const sockaddr*>(&to), sizeof to);
            asked = now;
        }
        fd_set set;
        FD_ZERO(&set);
        FD_SET(socket, &set);
        timeval wait{0, 20'000};
        if (select(static_cast<int>(socket) + 1, &set, nullptr, nullptr, &wait) <= 0) return std::nullopt;
        std::uint8_t b[256];
        // An error here means the companion's server is not up yet (Windows: WSAECONNRESET). Keep asking.
        const auto n = recv(socket, reinterpret_cast<char*>(b), sizeof b, 0);
        if (n <= 0) return std::nullopt;
        return gp_motion::decode({b, static_cast<std::size_t>(n)});
    }
};

int main(int argc, char** argv) {
#ifdef _WIN32
    WSADATA data;
    if (WSAStartup(MAKEWORD(2, 2), &data) != 0) return 1;
#endif
    const char* path = argc > 1 ? argv[1] : "gp-motion.csv";
    Link link(argc > 2 ? std::atoi(argv[2]) : gp_motion::kPort);
    std::FILE* out = std::fopen(path, "w");
    if (!out) {
        std::printf("Can't write %s\n", path);
        return 1;
    }
    std::fprintf(out, "move,server_id,sequence,time_us,gyro_x,gyro_y,gyro_z,accel_x,accel_y,accel_z\n");

    std::printf("Waiting for motion...\n");
    std::uint32_t first = 0;
    for (int got = 0; got < 2;)  // the first packet is only the last known reading
        if (auto s = link.next()) first = s->server_id, ++got;
    std::printf("Connected (server %08x).\n", static_cast<unsigned>(first));

    struct Move {
        const char* name;
        const char* tell;
    };
    static constexpr Move kMoves[] = {
        {"still", "Lay the phone flat, screen up, and leave it still"},
        {"yaw_left", "Hold it flat; turn it LEFT about 45 degrees (counterclockwise from above) and stop"},
        {"pitch_up", "Hold it flat; raise the FAR edge about 45 degrees and stop"},
        {"roll_left", "Hold it flat; raise the RIGHT edge about 45 degrees and stop"},
    };
    for (const Move& m : kMoves) {
        std::printf("\n%s.\n  Starts in 4 s...\n", m.tell);
        std::fflush(stdout);
        for (const auto t = Clock::now(); Clock::now() - t < milliseconds(4000);) link.next();
        std::printf("  GO (3 s)\n");
        std::fflush(stdout);
        int count = 0;
        std::uint64_t from = 0, last = 0;
        double turn[3] = {};
        for (const auto t = Clock::now(); Clock::now() - t < milliseconds(3000);) {
            const auto s = link.next();
            if (!s) continue;
            if (count++ == 0) from = last = s->time_us;
            const double dt = static_cast<double>(s->time_us - last) * 1e-6;
            last = s->time_us;
            turn[0] += s->gyro.x * dt;
            turn[1] += s->gyro.y * dt;
            turn[2] += s->gyro.z * dt;
            std::fprintf(out, "%s,%u,%u,%llu,%.4f,%.4f,%.4f,%.5f,%.5f,%.5f\n", m.name,
                         static_cast<unsigned>(s->server_id), static_cast<unsigned>(s->sequence),
                         static_cast<unsigned long long>(s->time_us), s->gyro.x, s->gyro.y, s->gyro.z, s->accel.x,
                         s->accel.y, s->accel.z);
        }
        const double seconds = static_cast<double>(last - from) * 1e-6;
        std::printf("  %d samples, %.0f Hz, turned x %+.1f  y %+.1f  z %+.1f degrees\n", count,
                    seconds > 0 ? (count - 1) / seconds : 0.0, turn[0], turn[1], turn[2]);
    }
    std::fclose(out);
    std::printf("\nSaved %s. Expected: yaw_left y about +45, pitch_up x about +45, roll_left z about +45.\n", path);
    return 0;
}
