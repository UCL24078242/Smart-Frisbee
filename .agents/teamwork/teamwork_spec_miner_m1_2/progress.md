# Progress Log — `teamwork_spec_miner_m1_2`

Last visited: 2026-11-21T11:30:00Z

## Completed Steps
- [x] Read `ORIGINAL_REQUEST.md`, `PROJECT.md`, `survey_2/handoff.md`, `survey_3/handoff.md`.
- [x] Downloaded and parsed full primary PDF `DW3000 Datasheet v1.1` (LCSC `atta.szlcsc.com`) and `DW3_QM33_API_Guide` (Qorvo Tech Forum). Verified Table 4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 15, 19, 22, 24.
- [x] Verified Qorvo **PCN 26-0105** scope via `needcode.io` & RFMW (`DW3220` Discontinued on RFMW, `DW3120` & `DW3220` LTB until `28 Feb 2027`, whereas `DW3110` & `DW3210` remain `Production` with no EOL notice).
- [x] Downloaded and parsed full primary PDF `QM35825 Data Sheet Rev. D` (Sep 2025, 48 pp., via LCSC `C49038674`). Verified Tables 1–26.
- [x] Downloaded and parsed full primary PDF `SR1020 Datasheet Rev. 1.1` (Mar 2022, 46 pp., via `sparkmicro.com`). Verified Tables 1–16 and confirmed ZERO hardware ToF/ranging specs exist in Rev 1.1.
- [x] Downloaded and parsed Microchip `ATA8352` public PDFs (`DS50003129A`, `DS00004089`, `DS00004113B`); identified `DS70005450A` is gated `"mchp:IsSecure":true` on `ww1.microchip.com`.

## Remaining Steps
- [ ] Download Microchip `DS00003770` (Module App Note), `DS00003781A`, `DS00003909` and verify any public `DS70005450A` mirror / exact Table specs for `ATA8352`.
- [ ] Probe `QM33110W` and `QM33120W` complete Table 5, 8, 9, 11, 15 numbers and SPI/package/pricing/stock.
- [ ] Verify distributor pricing & stock for `DW3220`, `DW3210`, `DW3110`, `DW3120`, `QM33110W`, `QM33120W`, `QM35825` (+ `ACT88329`/SDK gating), `ATA8352`, `SR1020`.
- [ ] Verify primary vendor NDA/stock status for `NXP SR040/SR150/SR100T`, `Apple U1/U2`, `Chipsbank CBU5000V210`, `GiantSemi GT1500`.
- [ ] Write complete Category 2 Specification Matrix to `handoff.md` and send summary message to parent.
