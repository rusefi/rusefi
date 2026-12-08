#include "pch.h"
#include "hip9011_logic.h"

namespace {
struct Exchange { uint8_t tx, rx; };

class RecordedSpi : public Hip9011HardwareInterface {
public:
    explicit RecordedSpi(std::initializer_list<Exchange> exchanges) : frames(exchanges) {}

    int sendSyncCommand(uint8_t tx, uint8_t *reply) override {
        EXPECT_LT(index, frames.size());
        if (index >= frames.size()) return -1;
        auto frame = frames[index++];
        EXPECT_EQ(frame.tx, tx);
        if (reply) *reply = frame.rx;
        return checkResponseAdvMode(tx, frame.rx);
    }

    std::vector<Exchange> frames;
    size_t index = 0;
};
}

TEST(Hip9011, AdvancedModeSignature) {
    RecordedSpi spi({{0x00, 0x8e}, {0x80, 0x01}, {0xc0, 0xe0}, {0xc0, 0x71}});
    HIP9011 chip(&spi);
    EXPECT_EQ(0, chip.testAdvancedMode());
    EXPECT_EQ(spi.frames.size(), spi.index);

    RecordedSpi echo({{0x00, 0x00}, {0x80, 0x80}});
    HIP9011 absent(&echo);
    EXPECT_LT(absent.testAdvancedMode(), 0);
}

TEST(Hip9011, ReadsTenBitsWhileSelectingNextChannel) {
    RecordedSpi spi({{0x48, 0}, {0xe1, 0x34}, {0xe1, 0xc0},
                     {0x48, 0}, {0xe0, 0}, {0xe0, 0},
                     {0x48, 0}, {0xe1, 0x34}, {0xe1, 0xc1}});
    HIP9011 chip(&spi);
    chip.prescaler = HIP_10MHZ_PRESCALER;
    EXPECT_EQ(0x334, chip.readValueAndSelectChannel(1));
    EXPECT_EQ(1, chip.channelIdx);
    EXPECT_EQ(0, chip.readValueAndSelectChannel(0));
    EXPECT_EQ(0, chip.channelIdx);
    EXPECT_LT(chip.readValueAndSelectChannel(1), 0);
    EXPECT_EQ(0, chip.channelIdx);
    EXPECT_EQ(spi.frames.size(), spi.index);
}
