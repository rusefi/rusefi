#pragma once

#include "engine_test_helper.h"
#include <initializer_list>

// Compare every occupied slot in order. Expired codes leave a None slot in the buffer.
inline void expectRecentWarnings(std::initializer_list<ObdCode> expected) {
	auto* warnings = getRecentWarnings();
	ASSERT_EQ(expected.size(), warnings->getCount());
	size_t index = 0;
	for (auto code : expected) {
		EXPECT_EQ(code, warnings->get(index).Code) << "warning slot " << index;
		index++;
	}
}
