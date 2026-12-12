#!/usr/bin/env bash

# Reference: firmware/setup_linux_environment.sh

# install dependencies
sudo bash misc/actions/ubuntu-install-tools.sh --ci
sudo bash misc/actions/apt-install.sh build-essential gcc gdb gcc-multilib make openjdk-11-jdk-headless xxd libncurses5 libncursesw5

# delete any old tools, create a new folder, and go there
rm -rf ~/.rusefi-tools
mkdir ~/.rusefi-tools
dir=$(realpath firmware)
cd ~/.rusefi-tools

cd ${dir}
make -j$(nproc)
