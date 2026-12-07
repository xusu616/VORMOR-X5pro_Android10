"""Offline ARM emulation only. Never writes a bootloader image or touches a device."""
from dataclasses import dataclass
from pathlib import Path
import argparse
import hashlib
import json
import struct

from unicorn import Uc, UC_ARCH_ARM, UC_MODE_THUMB, UC_HOOK_CODE
from unicorn.arm_const import (
    UC_ARM_REG_R0, UC_ARM_REG_R4, UC_ARM_REG_R5, UC_ARM_REG_R6, UC_ARM_REG_R7,
    UC_ARM_REG_R8, UC_ARM_REG_R9, UC_ARM_REG_R10, UC_ARM_REG_R11,
    UC_ARM_REG_SP, UC_ARM_REG_LR, UC_ARM_REG_PC,
)
from keystone import Ks, KS_ARCH_ARM, KS_MODE_THUMB
from capstone import Cs, CS_ARCH_ARM, CS_MODE_THUMB
from build_lk_recovery_keys import EXPECTED_SHA, PATCH_START, PATCH_END, PATCH_BYTES, patched_lk

LINK_BASE = 0x81E00000
MEM_SIZE = 0x80000
START = 0x1C5C
GOT_START = 0x482D4
MODE_SLOT = GOT_START + 0x228
BOOTARG_SLOT = GOT_START + 0x260


@dataclass(frozen=True)
class Scenario:
    name: str
    up: bool = False
    down: bool = False
    charging: bool = False
    rtc_recovery: bool = False
    bcb_recovery: bool = False
    rtc_fastboot: bool = False
    preloader_mode: int = 0
    factory_forbidden: bool = False


def candidate_fragment():
    # Reuse only the three diagnostic print calls. The original charging path follows it.
    delta = MODE_SLOT - (PATCH_START + 10 + 4)
    source = f"""
        movs r0, #1
        bl {LINK_BASE + 0x3788:#x}
        cbz r0, {LINK_BASE + PATCH_END:#x}
        ldr r3, [pc, #8]
        add r3, pc
        ldr r3, [r3]
        movs r2, #2
        str r2, [r3]
        pop {{r4, pc}}
        .word {delta:#x}
    """
    encoded, _ = Ks(KS_ARCH_ARM, KS_MODE_THUMB).asm(source, LINK_BASE + PATCH_START)
    code = bytes(encoded)
    assert len(code) == 24
    instructions = list(Cs(CS_ARCH_ARM, CS_MODE_THUMB).disasm(code[:20], LINK_BASE + PATCH_START))
    assert instructions[4].address == LINK_BASE + PATCH_START + 10
    assert instructions[-1].mnemonic == "pop"
    assert instructions[1].op_str == f"#{LINK_BASE + 0x3788:#x}"
    assert instructions[2].op_str.endswith(f"{LINK_BASE + PATCH_END:#x}")
    fragment = code + b"\x00\xbf" * ((PATCH_END - PATCH_START - len(code)) // 2)
    assert fragment == PATCH_BYTES, "Fixed build bytes differ from the independently assembled candidate"
    return fragment


def expected_mode(scenario, patched):
    if scenario.preloader_mode:
        return scenario.preloader_mode
    if scenario.rtc_fastboot:
        return 99
    if scenario.rtc_recovery or scenario.bcb_recovery or (patched and scenario.up):
        return 2
    if scenario.charging:
        return 8
    return 0


def execute(payload, scenario, patched, base, fragment):
    vm = Uc(UC_ARCH_ARM, UC_MODE_THUMB)
    vm.mem_map(base, MEM_SIZE)
    vm.mem_write(base, payload)
    # Model LK's GOT relocation when testing an alternative execution address.
    for offset in range(GOT_START, len(payload) - 3, 4):
        value = struct.unpack_from("<I", payload, offset)[0]
        if LINK_BASE <= value < LINK_BASE + MEM_SIZE:
            vm.mem_write(base + offset, struct.pack("<I", value + base - LINK_BASE))
    if patched:
        vm.mem_write(base + PATCH_START, fragment)
    mode_address = struct.unpack("<I", vm.mem_read(base + MODE_SLOT, 4))[0]
    argument_pointer = struct.unpack("<I", vm.mem_read(base + BOOTARG_SLOT, 4))[0]
    bootargs = base + 0x68000
    vm.mem_write(argument_pointer, struct.pack("<I", bootargs))
    if scenario.factory_forbidden:
        vm.mem_write(bootargs + 0x58D4, struct.pack("<II", 0x4C4C4C4C, 1))
    vm.mem_map(0x10002000, 0x1000)
    keys = 0xFFFF & ~(int(scenario.up) << 1) & ~int(scenario.down)
    vm.mem_write(0x10002004, struct.pack("<H", keys))
    stack = 0x90000000
    vm.mem_map(stack, 0x10000)
    initial_sp = stack + 0xFFF0
    vm.reg_write(UC_ARM_REG_SP, initial_sp)
    vm.reg_write(UC_ARM_REG_LR, stack | 1)
    saved = [UC_ARM_REG_R4, UC_ARM_REG_R5, UC_ARM_REG_R6, UC_ARM_REG_R7,
             UC_ARM_REG_R8, UC_ARM_REG_R9, UC_ARM_REG_R10, UC_ARM_REG_R11]
    sentinels = {register: 0xA4000000 + i for i, register in enumerate(saved)}
    for register, value in sentinels.items():
        vm.reg_write(register, value)
    calls = []
    returned = False

    def write_mode(value):
        vm.mem_write(mode_address, struct.pack("<I", value))

    def callback(machine, address, size, data):
        nonlocal returned
        if address == stack:
            returned = True
            machine.emu_stop()
            return
        offset = address - base
        if offset == 0x3788:
            # Execute the real OEM keypad function against the virtual active-low register.
            calls.append(machine.reg_read(UC_ARM_REG_R0))
            return
        if offset == 0x15598:
            result = int(scenario.preloader_mode != 0)
            if result:
                write_mode(scenario.preloader_mode)
        elif offset == 0xA814:
            result = int(scenario.rtc_fastboot)
        elif offset == 0xA838:
            result = int(scenario.rtc_recovery)
        elif offset == 0x3B68:
            result = int(scenario.bcb_recovery)
            if result:
                write_mode(2)
        elif offset == 0x14AC8:
            result = int(scenario.charging)
            if result:
                write_mode(8)
        elif offset == 0x3768:
            result = 100
        elif offset in (0x1A794, 0x1A2C0, 0x37E8, 0x1DCDC, 0x1E2DC, 0xA7D0):
            # Crash detection, PMIC/RTC I/O and output are environment boundaries, not simulated hardware.
            result = 0
        else:
            return
        machine.reg_write(UC_ARM_REG_R0, result)
        machine.reg_write(UC_ARM_REG_PC, machine.reg_read(UC_ARM_REG_LR))

    vm.hook_add(UC_HOOK_CODE, callback)
    vm.emu_start(base + START | 1, stack, count=1000)
    # emu_start can stop directly at its end address without calling the hook there.
    assert returned or vm.reg_read(UC_ARM_REG_PC) == stack
    assert vm.reg_read(UC_ARM_REG_SP) == initial_sp
    assert all(vm.reg_read(register) == value for register, value in sentinels.items())
    mode = struct.unpack("<I", vm.mem_read(mode_address, 4))[0]
    expected = expected_mode(scenario, patched)
    assert mode == expected, (scenario.name, patched, hex(base), mode, expected)
    explicit_request = (scenario.preloader_mode or scenario.rtc_fastboot or
                        scenario.rtc_recovery or scenario.bcb_recovery)
    assert calls == ([1] if patched and not explicit_request else [])
    return {"scenario": scenario.name, "patchedInMemory": patched, "executionBase": hex(base),
            "bootMode": mode, "keyCalls": calls, "stackAndCalleeSavedRegistersPreserved": True}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--lk", type=Path, required=True, help="Unmodified, full LK partition image")
    parser.add_argument("--output", type=Path, required=True, help="New JSON report; never a flashable image")
    parser.add_argument("--candidate", type=Path, help="Also verify this built image is exactly the simulated patch")
    args = parser.parse_args()
    image = args.lk.read_bytes()
    if hashlib.sha256(image).hexdigest() != EXPECTED_SHA:
        raise ValueError("Input SHA-256 does not match the original LK this analysis describes")
    candidate_sha = None
    if args.candidate:
        candidate = args.candidate.read_bytes()
        if candidate != patched_lk(image):
            raise ValueError("Candidate image differs from the fixed-source patch; refusing to validate it")
        candidate_sha = hashlib.sha256(candidate).hexdigest()
    payload = image[512:512 + struct.unpack_from("<I", image, 4)[0]]
    fragment = candidate_fragment()
    assert len(fragment) == PATCH_END - PATCH_START
    cases = [Scenario("normal"), Scenario("volume-down", down=True), Scenario("volume-up", up=True),
             Scenario("both-volume-keys", up=True, down=True), Scenario("charger", charging=True),
             Scenario("charger-volume-up", charging=True, up=True),
             Scenario("rtc-recovery", rtc_recovery=True), Scenario("rtc-recovery-up", rtc_recovery=True, up=True),
             Scenario("bcb-recovery", bcb_recovery=True), Scenario("bcb-recovery-up", bcb_recovery=True, up=True),
             Scenario("rtc-fastboot", rtc_fastboot=True), Scenario("rtc-fastboot-up", rtc_fastboot=True, up=True),
             Scenario("preloader-recovery", preloader_mode=2), Scenario("preloader-recovery-up", preloader_mode=2, up=True),
             Scenario("preloader-factory", preloader_mode=4), Scenario("preloader-factory-up", preloader_mode=4, up=True),
             Scenario("factory-forbidden-up", up=True, factory_forbidden=True)]
    results = [execute(payload, case, patched, base, fragment)
               for base in [LINK_BASE, 0x82000000, 0x46000000]
               for patched in [False, True] for case in cases]
    report = {"sourceImageSha256": EXPECTED_SHA, "emulationRunsPassed": len(results),
              "candidateImageSha256": candidate_sha,
              "candidateFileOffset": hex(512 + PATCH_START), "candidateBytes": len(fragment),
              "originalBytesHex": payload[PATCH_START:PATCH_END].hex(),
              "candidateBytesHex": fragment.hex(), "noFlashableImageWritten": True,
              "limitations": ["PMIC, RTC, BCB and preloader outcomes are modeled external inputs",
                              "Does not validate physical boot timing or hardware keypad initialization"],
              "results": results}
    with args.output.open("x", encoding="utf-8") as output:
        output.write(json.dumps(report, indent=2) + "\n")
    print(json.dumps({key: value for key, value in report.items() if key not in ["results"]}, indent=2))


if __name__ == "__main__":
    main()
