/**
 * @file test_qc_dynamic_outputs.cpp
 *
 * HW QC outputs: the board's hard-coded list is reported until a dynamic list
 * is built, see qc_dynamic_outputs.cpp
 */

#include "pch.h"

#include "board_overrides.h"
#include "qc_dynamic_outputs.h"

static Gpio hardCoded[] = { Gpio::A1, Gpio::A2, Gpio::A3 };

struct QcDynamicOutputsTest : public ::testing::Test {
	void SetUp() override {
		qcDynamicOutputsReset();
		custom_board_getMetaOutputsCount = []() { return (int)efi::size(hardCoded); };
		custom_board_getMetaLowSideOutputsCount = []() { return 2; };
		custom_board_getMetaOutputs = []() { return hardCoded; };
	}

	void TearDown() override {
		qcDynamicOutputsReset();
		custom_board_getMetaOutputsCount.reset();
		custom_board_getMetaLowSideOutputsCount.reset();
		custom_board_getMetaOutputs.reset();
	}
};

TEST_F(QcDynamicOutputsTest, hardCodedByDefault) {
	EXPECT_FALSE(qcDynamicOutputsActive());
	EXPECT_EQ(3, getBoardMetaOutputsCount());
	EXPECT_EQ(2, getBoardMetaLowSideOutputsCount());
	EXPECT_EQ(hardCoded, getBoardMetaOutputs());
	// nothing to mark as high side while the dynamic list is empty
	EXPECT_FALSE(qcDynamicOutputsSetLowSideCount(1));
}

TEST_F(QcDynamicOutputsTest, dynamicReplacesHardCoded) {
	EXPECT_TRUE(qcDynamicOutputsAdd(Gpio::B5));
	EXPECT_TRUE(qcDynamicOutputsActive());
	EXPECT_EQ(1, getBoardMetaOutputsCount());
	EXPECT_EQ(Gpio::B5, getBoardMetaOutputs()[0]);
	// all low side until told otherwise
	EXPECT_EQ(1, getBoardMetaLowSideOutputsCount());

	EXPECT_TRUE(qcDynamicOutputsAdd(Gpio::B6));
	EXPECT_EQ(2, getBoardMetaLowSideOutputsCount());
	EXPECT_TRUE(qcDynamicOutputsSetLowSideCount(1));
	EXPECT_EQ(2, getBoardMetaOutputsCount());
	EXPECT_EQ(1, getBoardMetaLowSideOutputsCount());
	EXPECT_FALSE(qcDynamicOutputsSetLowSideCount(3));
	EXPECT_FALSE(qcDynamicOutputsSetLowSideCount(-1));
	EXPECT_EQ(1, getBoardMetaLowSideOutputsCount());

	qcDynamicOutputsReset();
	EXPECT_EQ(3, getBoardMetaOutputsCount());
	EXPECT_EQ(2, getBoardMetaLowSideOutputsCount());
	EXPECT_EQ(hardCoded, getBoardMetaOutputs());
}

TEST_F(QcDynamicOutputsTest, upToEightOutputs) {
	for (int i = 0; i < QC_DYNAMIC_OUTPUTS_MAX; i++) {
		EXPECT_TRUE(qcDynamicOutputsAdd(Gpio::C0 + i));
	}
	EXPECT_FALSE(qcDynamicOutputsAdd(Gpio::D0));
	EXPECT_EQ(QC_DYNAMIC_OUTPUTS_MAX, getBoardMetaOutputsCount());
	EXPECT_EQ(Gpio::C0 + 7, getBoardMetaOutputs()[7]);
}
