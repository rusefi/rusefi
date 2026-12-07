"""Check CPU-load configuration in builds without a hardware cycle counter."""
from pathlib import Path
import subprocess
import unittest


ROOT = Path(__file__).resolve().parents[2]


class CpuLoadConfig(unittest.TestCase):
    def test_host_cpu_load_flag(self):
        for header in ("simulator/simulator/efifeatures.h", "unit_tests/efifeatures.h"):
            with self.subTest(header=header):
                source = f"""
                    #include <rusefi/true_false.h>
                    #include "{header}"
                    #if EFI_CPU_LOAD
                    #error Hardware CPU load measurement must be disabled on the host
                    #endif
                """
                subprocess.run(
                    ["c++", "-E", "-Werror=undef", "-fno-rtti", "-x", "c++", "-I.",
                     "-Ifirmware/libfirmware/util/include", "-"],
                    cwd=ROOT, input=source, text=True, check=True,
                    stdout=subprocess.DEVNULL,
                )


if __name__ == "__main__":
    unittest.main()
