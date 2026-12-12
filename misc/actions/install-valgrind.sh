#!/bin/bash

#
# install-valgrind.sh - Install Valgrind memory analysis tool
#
# Installs valgrind, used for detecting memory errors in unit tests.
#

sudo bash "$(dirname "${BASH_SOURCE[0]}")/apt-install.sh" valgrind
