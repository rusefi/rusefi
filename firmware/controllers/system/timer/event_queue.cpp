/**
 * @file event_queue.cpp
 * This is a data structure which keeps track of all pending events
 * Implemented as a linked list, which is fine since the number of
 * pending events is pretty low
 * todo: MAYBE migrate to a better data structure, but that's low priority
 *
 * this data structure is NOT thread safe
 *
 * @date Apr 17, 2014
 * @author Andrey Belomutskiy, (c) 2012-2020
 */

#include "pch.h"

#include "event_queue.h"
#include "efitime.h"

#ifndef EFI_UNIT_TEST_VERBOSE_ACTION
#define EFI_UNIT_TEST_VERBOSE_ACTION 0
#elif EFI_UNIT_TEST_VERBOSE_ACTION
#include <iostream>
#endif

#if EFI_UNIT_TEST
extern bool verboseMode;
#endif /* EFI_UNIT_TEST */

EventQueue::EventQueue(efidur_t lateDelay)
	: m_lateDelay(lateDelay)
{
	for (size_t i = 0; i < efi::size(m_pool); i++) {
		tryReturnScheduling(&m_pool[i]);
	}

	// the loop above walked the counter negative, reset now that the whole pool is free
	m_usedPoolSlots = 0;
	m_maxUsedPoolSlots = 0;

#if EFI_PROD_CODE
	getTunerStudioOutputChannels()->schedulingUsedCount = 0;
#endif
}

scheduling_s* EventQueue::getFreeScheduling() {
	auto retVal = m_freelist;

#if EFI_UNIT_TEST
	if (!retVal) {
		// scheduled events are silently dropped when this happens - see insertTask
		printf("POOL_EXHAUSTED: scheduling freelist empty, queue size %d\r\n", size());
		if (verboseMode) {
			for (scheduling_s* cur = m_head; cur; cur = cur->next) {
				bool fromPool = cur >= &m_pool[0] && cur <= &m_pool[efi::size(m_pool) - 1];
				printf("  queued%s: %s at %d\r\n", fromPool ? "(pool)" : "", cur->action.getCallbackName(), (int)cur->getMomentNt());
			}
		}
	}
#endif

	if (retVal) {
		m_freelist = retVal->next;
		retVal->next = nullptr;

		m_usedPoolSlots++;
		if (m_usedPoolSlots > m_maxUsedPoolSlots) {
			m_maxUsedPoolSlots = m_usedPoolSlots;
		}

#if EFI_PROD_CODE
		getTunerStudioOutputChannels()->schedulingUsedCount++;
#endif
	}

	return retVal;
}

void EventQueue::tryReturnScheduling(scheduling_s* sched) {
	// Only return this scheduling to the free list if it's from the correct pool
	if (sched >= &m_pool[0] && sched <= &m_pool[efi::size(m_pool) - 1]) {
		sched->next = m_freelist;
		m_freelist = sched;

		m_usedPoolSlots--;

#if EFI_PROD_CODE
		getTunerStudioOutputChannels()->schedulingUsedCount--;
#endif
	}
}

EventQueue::InsertResult EventQueue::insertTask(scheduling_s *scheduling, efitick_t timeNt, action_s const& action) {
	ScopePerf perf(PE::EventQueueInsertTask);

	if (!scheduling) {
		scheduling = getFreeScheduling();

		// If still null, the free list is empty and all schedulings in the pool have been expended.
		if (!scheduling) {
			// Unit tests hit this by design: many trigger tests advance time without invoking
			// the executor, so pool-backed events legitimately accumulate - see POOL_EXHAUSTED
			// diagnostics in getFreeScheduling. On real hardware the queue drains in real time
			// and legitimate load stays tiny (see test_scheduling_pool.cpp), so an empty pool
			// means events are stuck in the queue (drain stall or far-future timestamps).
#if EFI_PROD_CODE
			// queue size plus how far the first/last events are from now tell the failure modes
			// apart: strongly negative headInUs = queue not draining; strongly positive tailInUs
			// = events scheduled far in the future (eg angle scheduling with a bogus-low rpm after
			// a trigger disturbance); small queue size = slots leaked outside the queue
			scheduling_s* tail = m_head;
			while (tail && tail->next) {
				tail = tail->next;
			}
			efitick_t nowNt = getTimeNowNt();
			criticalError("No slots in scheduling pool, queue size %d, headInUs %d, tailInUs %d",
					size(), m_head ? (int)NT2US(m_head->getMomentNt() - nowNt) : 0,
					tail ? (int)NT2US(tail->getMomentNt() - nowNt) : 0);
#endif
			return InsertResult::Failed;
		}
	}

	assertListIsSorted();
	efiAssert(ObdCode::CUSTOM_ERR_ASSERT, action.getCallback() != nullptr, "NULL callback", InsertResult::Failed);

// please note that simulator does not use this code at all - simulator uses signal_executor_sleep

	if (scheduling->action) {
#if EFI_UNIT_TEST
		if (verboseMode) {
			printf("Already scheduled was %d\r\n", (int)scheduling->getMomentNt());
			printf("Already scheduled now %d\r\n", (int)timeNt);
		}
#endif /* EFI_UNIT_TEST */
		return InsertResult::Failed;
	}

	scheduling->setMomentNt(timeNt);
	scheduling->action = action;

	if (!m_head || timeNt < m_head->getMomentNt()) {
		// here we insert into head of the linked list
		LL_PREPEND(m_head, scheduling);
		assertListIsSorted();
		return InsertResult::InsertedAtHead;
	} else {
		// here we know we are not in the head of the list, let's find the position - linear search
		scheduling_s *insertPosition = m_head;
		while (insertPosition->next != nullptr && insertPosition->next->getMomentNt() < timeNt) {
			insertPosition = insertPosition->next;
		}

		scheduling->next = insertPosition->next;
		insertPosition->next = scheduling;
		assertListIsSorted();
		return InsertResult::Inserted;
	}
}

// [tag:scheduling_pool_exhaustion] see Scheduler::scheduleTogether
EventQueue::InsertResult EventQueue::insertTogether(const TimedAction *actions, size_t count) {
	if (getAvailablePoolSlots() < static_cast<int>(count)) {
		// unlike a single dropped event, nothing is left half done: the caller skips the whole group
		warning(ObdCode::CUSTOM_ERR_SCHEDULING_ERROR, "Scheduler pool empty, event dropped");
		return InsertResult::Failed;
	}

	InsertResult result = InsertResult::Inserted;

	for (size_t i = 0; i < count; i++) {
		switch (insertTask(nullptr, actions[i].time, actions[i].action)) {
			case InsertResult::InsertedAtHead:
				result = InsertResult::InsertedAtHead;
				break;
			case InsertResult::Inserted:
				break;
			case InsertResult::Failed:
				// Can't happen: there was room for all of them, and pool storage is never already scheduled
				firmwareError(ObdCode::CUSTOM_ERR_SCHEDULING_ERROR, "insertTogether failed part way");
				return InsertResult::Failed;
		}
	}

	return result;
}

void EventQueue::remove(scheduling_s* scheduling) {
	assertListIsSorted();

	// Special case: event isn't scheduled, so don't cancel it
	if (!scheduling->action) {
		return;
	}

	// Special case: empty list, nothing to do
	if (!m_head) {
		return;
	}

	// Special case: is the item to remove at the head?
	if (scheduling == m_head) {
		m_head = m_head->next;
		scheduling->next = nullptr;
		scheduling->action = {};
	} else {
		auto prev = m_head;	// keep track of the element before the one to remove, so we can link around it
		auto current = prev->next;

		// Find our element
		while (current && current != scheduling) {
			prev = current;
			current = current->next;
		}

		// Walked off the end, this is an error since this *should* have been scheduled
		if (!current) {
			firmwareError(ObdCode::OBD_PCM_Processor_Fault, "EventQueue::remove didn't find element");
			return;
		}

		efiAssertVoid(ObdCode::OBD_PCM_Processor_Fault, current == scheduling, "current not equal to scheduling");

		// Link around the removed item
		prev->next = current->next;

		// Clean the item to remove
		current->next = nullptr;
		current->action = {};
	}

	assertListIsSorted();
}

/**
 * On this layer it does not matter which units are used - us, ms ot nt.
 *
 * This method is always invoked under a lock
 * @return Get the timestamp of the soonest pending action, skipping all the actions in the past
 */
expected<efitick_t> EventQueue::getNextEventTime(efitick_t nowNt) const {
	if (m_head) {
		if (m_head->getMomentNt() <= nowNt) {
			/**
			 * We are here if action timestamp is in the past. We should rarely be here since this 'getNextEventTime()' is
			 * always invoked by 'scheduleTimerCallback' which is always invoked right after 'executeAllPendingActions' - but still,
			 * for events which are really close to each other we would end up here.
			 *
			 * looks like we end up here after 'writeconfig' (which freezes the firmware) - we are late
			 * for the next scheduled event
			 */
			return nowNt + m_lateDelay;
		} else {
			return m_head->getMomentNt();
		}
	}

	return unexpected;
}

/**
 * See also maxPrecisionCallbackDuration for total hw callback time
 */
uint32_t maxEventCallbackDuration = 0;

/**
 * Invoke all pending actions prior to specified timestamp
 * @return number of executed actions
 */
int EventQueue::executeAll(efitick_t now) {
	ScopePerf perf(PE::EventQueueExecuteAll);

	int executionCounter = 0;

	assertListIsSorted();

	bool didExecute;
	do {
		didExecute = executeOne(now);
		executionCounter += didExecute ? 1 : 0;
	} while (didExecute);

	return executionCounter;
}

bool EventQueue::executeOne(efitick_t now) {
	// Read the head every time - a previously executed event could
	// have inserted something new at the head
	scheduling_s* current = m_head;

	// Queue is empty - bail
	if (!current) {
		return false;
	}

	// If the next event is far in the future, we'll reschedule
	// and execute it next time.
	// We do this when the next event is close enough that the overhead of
	// resetting the timer and scheduling an new interrupt is greater than just
	// waiting for the time to arrive.  On current CPUs, this is reasonable to set
	// around 10 microseconds.
	if (current->getMomentNt() > now + m_lateDelay) {
		return false;
	}

#if EFI_UNIT_TEST
//	efitick_t spinDuration = current->getMomentNt() - getTimeNowNt();
//	if (spinDuration > 0) {
//		throw std::runtime_error("Time Spin in unit test");
//	}
#endif

	// near future - spin wait for the event to happen and avoid the
	// overhead of rescheduling the timer.
	// yes, that's a busy wait but that's what we need here
	while (current->getMomentNt() > getTimeNowNt()) {
		UNIT_TEST_BUSY_WAIT_CALLBACK();
	}

	// step the head forward, unlink this element, clear scheduled flag
	m_head = current->next;
	current->next = nullptr;

	// Grab the action but clear it in the event so we can reschedule from the action's execution
	auto const action{ std::move(current->action) };

	tryReturnScheduling(current);
	current = nullptr;

#if EFI_DETAILED_LOGGING
	printf("QUEUE: execute current=%d param=%d\r\n", reinterpret_cast<uintptr_t>(current), action.getArgumentRaw());
#endif

	// Execute the current element
	{
		ScopePerf perf2(PE::EventQueueExecuteCallback);
#if EFI_DETAILED_LOGGING && EFI_UNIT_TEST_VERBOSE_ACTION
		std::cout << "EventQueue::executeOne: " << action.getCallbackName() << "(" << reinterpret_cast<uintptr_t>(action.getCallback()) << ") with raw arg = " << action.getArgumentRaw() << std::endl;
#endif
		action.execute();

#if EFI_UNIT_TEST
		// std::cout << "Executed at " << now << std::endl;
#endif
	}

	assertListIsSorted();
	return true;
}

int EventQueue::size() const {
	scheduling_s *tmp;
	int result;
	LL_COUNT(m_head, tmp, result);
	return result;
}

void EventQueue::assertListIsSorted() const {
#if EFI_UNIT_TEST || EFI_SIMULATOR
	int counter = 0;
	scheduling_s *current = m_head;
	while (current != nullptr && current->next != nullptr) {
		efiAssertVoid(ObdCode::CUSTOM_ERR_6623, current->getMomentNt() <= current->next->getMomentNt(), "list order");
		current = current->next;
		if (counter++ > 1'000'000'000)
			criticalError("EventQueue: looks like a loop?!");
	}
#endif // EFI_UNIT_TEST || EFI_SIMULATOR
}

scheduling_s * EventQueue::getHead() {
	return m_head;
}

// todo: reduce code duplication with another 'getElementAtIndexForUnitText'
scheduling_s *EventQueue::getElementAtIndexForUnitText(int index) {
	scheduling_s * current;

	LL_FOREACH(m_head, current)
	{
		if (index == 0) {
			return current;
		}
		index--;
	}

	return nullptr;
}

void EventQueue::clear() {
	// Flush the queue, resetting all scheduling_s as though we'd executed them
	while(m_head) {
		auto x = m_head;
		// link next element to head
		m_head = x->next;

		// Reset this element
		x->setMomentNt(0);
		x->next = nullptr;
		x->action = {};
	}

	m_head = nullptr;
}
