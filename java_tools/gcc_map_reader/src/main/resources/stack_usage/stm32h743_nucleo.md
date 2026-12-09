| Image | Entry | Name | Retained | Proxy | Scenario |
|---|---|---|---:|---:|---|
| firmware | main | main/process | 704 | - | startup fast callback |
| firmware | exception/ISR | exception/ISR | - | - | - |
| firmware | __idle_thread | idle | - | - | - |
| firmware | MainLoop::PeriodicTask | main loop | 208 | - | normal ADC processing |
| firmware | LuaThread::ThreadTask | Lua | - | - | - |
| firmware | CanRead::ThreadTask | CAN RX | 496 | - | CAN serial receive |
| firmware | BenchController::ThreadTask | bench test | 204 | - | idle production worker |
| firmware | StepperMotor::ThreadTask | stepper | 280 | - | startup redundant pedal check |
| firmware | TunerstudioThread::ThreadTask | TunerStudio | 744 | - | Ethernet TS with ARP |
| firmware | MicrosecondTimerWatchdogController::PeriodicTask | timer watchdog | 112 | - | normal watchdog sleep |
| firmware | CanWrite::ThreadTask | CAN TX | - | - | - |
| firmware | DcThread::PeriodicTask | electronic throttle | 312 | - | normal ETB update |
| firmware | storageManagerThread(void*) | storage manager | 292 | - | internal-flash tune burn |
| firmware | MMCmonThread(void*) | SD/MMC | 1436 | - | exFAT log creation |
| firmware | MassStorageController::ThreadTask | USB mass storage | 300 | - | SD READ/WRITE(10) |
| firmware | lwip_thread | lwIP driver | 192 | - | normal Ethernet delivery |
| firmware | tcpip_thread | lwIP TCP/IP | 584 | - | TCP write with ARP |
| firmware | pca9685_driver_thread(void*) | PCA9685 | - | - | - |
| bootloader | main | main/process | - | - | - |
| bootloader | exception/ISR | exception/ISR | - | - | - |
| bootloader | __idle_thread | idle | - | - | - |
| bootloader | BlinkyThread::main | LED | - | - | - |
