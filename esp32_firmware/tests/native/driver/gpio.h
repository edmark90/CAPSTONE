#pragma once
#include "Arduino.h"
using gpio_num_t = int;
constexpr int GPIO_DRIVE_CAP_3 = 3;
inline void gpio_reset_pin(gpio_num_t) {}
inline void gpio_set_drive_capability(gpio_num_t, int) {}
inline void gpio_set_level(gpio_num_t pin, int level) { digitalWrite(pin, level); }
