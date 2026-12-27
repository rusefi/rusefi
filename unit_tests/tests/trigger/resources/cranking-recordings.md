# Real engine cranking recordings

Look for **Starting RPM = 0** to find recordings that appear to begin with the engine at rest. **Started?** gives the eventual outcome independently.
The catalog covers the checked-in trigger and [ignition/injection](../../ignition_injection/resources/) recordings.
Links group originals, exports and related attempts with the same assessment. File counts do not measure independent starts.

- **Lead-in** means a quiet interval precedes the first pulse train. **Early** means the trace shows spin-up or an apparent first tooth without a clear stationary baseline. **Partial** means cranking is visible but the first movement is uncertain or missing.
- **Yes** means the trace reaches running speed, even if the engine then stalls. **No** means only cranking is visible or the plugs are removed. **Unclear** means a brief catch, clipping or signal quality prevents a decision. Outcomes apply only within the recording.
- **Starting RPM** is 0 for a quiet lead-in or apparent spin-up from rest. For an excerpt already in motion it estimates the first complete turn. A zero timestamp alone says nothing about engine speed.
- **Max RPM** estimates the fastest complete turn in the recorded interval. A dash means the speed is uncertain. Slash-separated values follow the recording order, with one value for identical results or multiple views of the same trace.

## ECU tooth and composite logs

| Engine or capture | Starting RPM | Max RPM | Recordings | Onset | Started? | Evidence |
|---|---:|---:|---|---|---|---|
| BMW E90 N52 | 0 | 1569 | [real-bmw-e90.teeth](real-bmw-e90.teeth) | Early | Yes | [Cranks, idles and dies](../test_real_bmw_e90_cam.cpp). |
| Citroën CX 2.5 | 174 / 207 | 215 / 207 | [cranking-1.teeth](Citroen-CX-2.5/cranking-1.teeth)<br>[cranking-2.teeth](Citroen-CX-2.5/cranking-2.teeth) | Partial | No | Both begin with regular teeth under starter load. No sustained rise. |
| Citroën CX 2.5 | 0 | 730 | [start.teeth](Citroen-CX-2.5/start.teeth) | Early | Unclear | Cam pulses briefly accelerate near 6 s, then slow again. |
| Citroën CX 2.5 | 0 | 752 | [crash.teeth](Citroen-CX-2.5/crash.teeth) | Early | Yes | Cam pulses narrow and stay fast after 37.9 s. The crank stream has gaps. |
| Citroën CX 2.5 | 0 | 2496 | [running-1860rpm.teeth](Citroen-CX-2.5/running-1860rpm.teeth) | Early | Yes | Includes cranking before the run. Battery voltage rises from about 11.6 to 13.9 V. |
| Dodge Hellcat | 0 | 187 | [hellcat-crank-tooth.csv](hellcat-crank-tooth.csv) | Early | No | Uneven initial teeth. [Replay peaks near 187 RPM](../test_real_chrysler_phaser.cpp) with filtering disabled. |
| Harley-Davidson | 218 | 264 | [hd-re-sd.teeth](hd-re-sd.teeth) | Partial | No | Opens at cranking speed and slows to a stop. |
| Harley-Davidson | 0 | 1955 | [hd-re-sd-2.teeth](hd-re-sd-2.teeth) | Early | Yes | Primary rises from about 200 to 1,900 transitions/s for several seconds, then slows. |
| Kawasaki 8−1 | 0 | 319 / 315 / 314 | [re_10.teeth](kawasaki_8-1_trigger_teeth_logs/with%20spark%20plug/re_10.teeth)<br>[re_11.teeth](kawasaki_8-1_trigger_teeth_logs/with%20spark%20plug/re_11.teeth)<br>[re_12.teeth](kawasaki_8-1_trigger_teeth_logs/with%20spark%20plug/re_12.teeth) | Early | No | Plugs installed. Battery voltage drops on the opening edges. [Session notes](kawasaki_8-1_trigger_teeth_logs/readme.md) cover the pauses and compression effects. |
| Kawasaki 8−1 | 312 | 313 | [2026-08-19_16.03.43.csv](kawasaki_8-1_trigger_teeth_logs/with%20spark%20plug/2026-08-19_16.03.43.csv) | Partial | No | Plugs installed. Composite excerpt at roughly 300 RPM. |
| Kawasaki 8−1 | 0 | 320 | [re_18.teeth](kawasaki_8-1_trigger_teeth_logs/without%20spark%20plug/re_18.teeth) | Early | No | Plugs removed. Battery voltage drops from 12.46 to 9.76 V on the opening edges. |
| Kawasaki 8−1 | 313 / 304 | 313 / 311 | [re_19.teeth](kawasaki_8-1_trigger_teeth_logs/without%20spark%20plug/re_19.teeth)<br>[re_20.teeth](kawasaki_8-1_trigger_teeth_logs/without%20spark%20plug/re_20.teeth) | Partial | No | Plugs removed. Both files open in motion. [Session notes](kawasaki_8-1_trigger_teeth_logs/readme.md) cover the pauses and compression effects. |
| Kawasaki 8−1 | 309 | 310 | [2026-08-19_16.13.12.csv](kawasaki_8-1_trigger_teeth_logs/without%20spark%20plug/2026-08-19_16.13.12.csv) | Partial | No | Plugs removed. Composite excerpt at roughly 300 RPM. |
| Nissan Maxima VQ35DE | 0 | 157 / 154 | [gen2-VQ35DE-2010-Nissan-Maxima-2.teeth](gen2-VQ35DE-2010-Nissan-Maxima-2.teeth)<br>[gen2-VQ35DE-2010-Nissan-Maxima.teeth](gen2-VQ35DE-2010-Nissan-Maxima.teeth) | Early | No | [Replay](../test_real_nissan_maxima.cpp) covers both slow crank attempts. Neither develops running speed. |
| Renix 44−2−2 | 552 | 688 | [renix_44_2_2.csv-another-one.csv](renix_44_2_2.csv-another-one.csv) | Partial | No | Includes a pause and renewed cranking. [Ends near 219 RPM](../test_real_renix_44_2_2.cpp). |
| Unidentified | 0 | — | [genmax.teeth](genmax.teeth) | Lead-in | Unclear | Pulse train begins around 34.94 s after an isolated pulse. Large gaps and erratic battery readings. |

## Logic analyzer recordings and CSV exports

| Engine or capture | Starting RPM | Max RPM | Recordings | Onset | Started? | Evidence |
|---|---:|---:|---|---|---|---|
| Arctic Cat | 0 | 2146 | [arctic-cat.csv](arctic-cat.csv) | Lead-in | Yes | Short [startup replay reaches 2,165 RPM](../test_real_arctic_cat.cpp). |
| Bosch Quick Start | 0 | 562 | [BQS-1.csv](BQS-1.csv)<br>[BQS-1.logicdata](BQS-1.logicdata) | Lead-in | Unclear | Channel 6 starts pulsing around 2.90 s and briefly speeds up. |
| Dodge Neon SRT-4 | 0 | 240 | [neonsrt4.csv](neonsrt4.csv)<br>[neonsrt4.logicdata](neonsrt4.logicdata) | Lead-in | No | [First sync near 226 RPM](../test_real_neon.cpp), then slows. |
| Ford Coyote | 0 | 2576 | [ford-coyote-ch1-crank-ch2-intake-cam-ch3exh-cam.logicdata](ford-coyote-ch1-crank-ch2-intake-cam-ch3exh-cam.logicdata)<br>[ford-coyote-exhaust-cam.csv](ford-coyote-exhaust-cam.csv)<br>[ford-coyote-intake-cam.csv](ford-coyote-intake-cam.csv) | Lead-in | Yes | Two cam exports. [Both end near 1,093 RPM](../test_real_ford_coyote.cpp). |
| GM 24x | 0 | 138 | [gm_24x_cranking.csv](gm_24x_cranking.csv) | Early | No | [77 to 139 RPM](../test_real_gm_24x.cpp). |
| Harley-Davidson | 0 | 800 | [hd-req-sync.sal](../../ignition_injection/resources/hd-req-sync.sal)<br>[hd-req-sync_1.csv](../../ignition_injection/resources/hd-req-sync_1.csv) | Lead-in | Yes | First burst accelerates from about 180 to 670 transitions/s, then slows. |
| Harley-Davidson | 0 | 270 / 228 | [hd-req-sync_3.csv](../../ignition_injection/resources/hd-req-sync_3.csv)<br>[hd-req-sync_4.csv](../../ignition_injection/resources/hd-req-sync_4.csv) | Lead-in | No | Later windows of the same SAL. [Cranking replay](../../ignition_injection/test_hd_cranking.cpp) includes 184 RPM in window 3. |
| Harley-Davidson | 0 | 838 | [hd-req-sync-another-one.sal](../../ignition_injection/resources/hd-req-sync-another-one.sal)<br>[hd-req-sync-another-one_1.csv](../../ignition_injection/resources/hd-req-sync-another-one_1.csv)<br>[hd-req-sync-another-one_2.csv](../../ignition_injection/resources/hd-req-sync-another-one_2.csv) | Lead-in | Unclear | Overlapping exports show a short surge near the end of the first attempt. |
| Harley-Davidson | 0 | 242 | [hd-req-sync-another-one_3.csv](../../ignition_injection/resources/hd-req-sync-another-one_3.csv) | Lead-in | No | Later window stays near 180 transitions/s. |
| Harley-Davidson | 0 | 280 | [orange-2-first-9-seconds.csv](../../ignition_injection/resources/orange-2-first-9-seconds.csv) | Lead-in | No | [Truncated capture](../../ignition_injection/test_hd_cranking2.cpp) includes a pause and a second burst. |
| Honda Civic K20 | 0 | 1382 | [civic-K20-cranking.csv](civic-K20-cranking.csv)<br>[civic-K20-cranking.logicdata](civic-K20-cranking.logicdata) | Lead-in | Yes | Initial noise, then [1,182 RPM](../test_real_k20.cpp). |
| Honda K24A2 | 0 | 190 / 185 | [cranking_honda_k24a2_no_plugs.csv](cranking_honda_k24a2_no_plugs.csv)<br>[cranking_honda_k24a2_no_plugs_2.csv](cranking_honda_k24a2_no_plugs_2.csv) | Early | No | Plugs removed. Opening tooth intervals shorten rapidly. [About 190 RPM](../test_real_k24a2.cpp). |
| Mazda Miata NA | 0 | 1112 | [cranking_na_3.csv](cranking_na_3.csv)<br>[na_cranking3.logicdata](na_cranking3.logicdata) | Lead-in | Unclear | [228 to 738 and back to 191 RPM](../test_real_cranking_miata_NA.cpp). |
| Mazda Miata NA | 0 | 785 | [cranking_na_4.csv](cranking_na_4.csv)<br>[na_cranking4.logicdata](na_cranking4.logicdata) | Lead-in | Yes | [Sustains about 600 RPM](../test_real_cranking_miata_na6.cpp). |
| Mazda Miata NB2 | 0 | 1478 | [nb2-cranking-good.csv](nb2-cranking-good.csv) | Lead-in | Yes | [Ends at 876 RPM](../test_real_nb2_cranking.cpp). |
| Mazda Miata NB2 | 0 | 1410 | [nb2-cranking-good-missing-injector-1.csv](nb2-cranking-good-missing-injector-1.csv) | Lead-in | Yes | Reaches about 160 crank transitions/s, then [drops to 316 RPM](../test_real_nb2_cranking.cpp). |
| Mazda Miata NB2 | 0 | 1161 / 552 | [nb2_rev-d-1.csv](nb2_rev-d-1.csv)<br>[nb2_rev-d-1.logicdata](nb2_rev-d-1.logicdata)<br>[nb2_rev-d-2.csv](nb2_rev-d-2.csv)<br>[nb2_rev-d-2.logicdata](nb2_rev-d-2.logicdata) | Lead-in | Unclear | Short acceleration before the trace slows or ends. |
| Mazda Miata NB2 | 0 | 983 / 1374 | [nb2_rev-d-3.csv](nb2_rev-d-3.csv)<br>[nb2_rev-d-3.logicdata](nb2_rev-d-3.logicdata)<br>[nb2_rev-d-4.csv](nb2_rev-d-4.csv)<br>[nb2_rev-d-4.logicdata](nb2_rev-d-4.logicdata) | Lead-in | Unclear | Distinct acceleration late in each trace. Little follow-up at speed. |
| Mitsubishi 3000GT | 0 | 194 | [3000gt.csv](3000gt.csv)<br>[3000gt.logicdata](3000gt.logicdata) | Lead-in | No | [About 196 RPM at first sync](../test_real_6g72_3000gt.cpp), then steady cranking. |
| Mitsubishi 3000GT | 0 | 1405 | [3000gt_crank_cam_cranking.csv](3000gt_crank_cam_cranking.csv)<br>[3000gt_crank_cam_cranking.logicdata](3000gt_crank_cam_cranking.logicdata) | Lead-in | Yes | Crank reaches about 140 transitions/s, then slows sharply. |
| Mitsubishi 3000GT | 0 | 1599 / 1542 | [3000gt_crank_cam_cranking_2.csv](3000gt_crank_cam_cranking_2.csv)<br>[3000gt_crank_cam_cranking_2.logicdata](3000gt_crank_cam_cranking_2.logicdata)<br>[3000gt_crank_cam_cranking_idle.csv](3000gt_crank_cam_cranking_idle.csv)<br>[3000gt_crank_cam_cranking_idle.logicdata](3000gt_crank_cam_cranking_idle.logicdata) | Lead-in | Yes | Both settle near 95 crank transitions/s after the initial flare. |
| Mitsubishi 3000GT | 0 | 804 | [3000gt_cranking_cam_first_crank_second.logicdata](3000gt_cranking_cam_first_crank_second.logicdata)<br>[3000gt_cranking_cam_first_crank_second_only_cam.csv](3000gt_cranking_cam_first_crank_second_only_cam.csv) | Lead-in | Yes | Cam-only export rises from about 10 to 50 transitions/s. |
| Mitsubishi 3000GT | 0 | 358 / 372 | [3000gt_cranking_rusefi.csv](3000gt_cranking_rusefi.csv)<br>[3000gt_cranking_rusefi.logicdata](3000gt_cranking_rusefi.logicdata)<br>[3000gt_cranking_rusefi_2.csv](3000gt_cranking_rusefi_2.csv)<br>[3000gt_cranking_rusefi_2.logicdata](3000gt_cranking_rusefi_2.logicdata) | Lead-in | Unclear | Some acceleration followed by slowdown or a retry. |
| Mitsubishi 4G93 | 0 | 219 | [4g93-cranking-cam-only.csv](4g93-cranking-cam-only.csv)<br>[4g93-cranking.csv](4g93-cranking.csv) | Lead-in | No | [Crank/cam and cam-only views](../test_real_4g93.cpp) stay at cranking speed. |
| Mitsubishi 4G93 | 0 | 234 | [4g93start-no-spark-plugs.logicdata](4g93start-no-spark-plugs.logicdata) | Lead-in | No | Plugs removed. |
| Mitsubishi 4G93 | 0 | 218 | [4g93start-with-spark-plugs.logicdata](4g93start-with-spark-plugs.logicdata) | Lead-in | No | Plugs installed. First cam edge at 1.682 s matches the cam-only CSV. The four-edge pattern repeats every 0.55–0.60 s. |
| Mitsubishi 6G75 | 0 | 165 / 167 | [6g75-without-spark-crank.csv](6g75-without-spark-crank.csv)<br>[6g75-without-spark-crank.logicdata](6g75-without-spark-crank.logicdata)<br>[6g75-withsparkplugs-cranking.csv](6g75-withsparkplugs-cranking.csv)<br>[6g75-withsparkplugs-cranking.logicdata](6g75-withsparkplugs-cranking.logicdata) | Lead-in | No | [With and without plugs](../test_real_6g75.cpp). Both remain at cranking speed. |
| Nissan HR12DDR | 0 | 245 | [nissan-HR12DDR-no-spark-plugs.csv](nissan-HR12DDR-no-spark-plugs.csv)<br>[nissan-HR12DDR-no-spark-plugs.logicdata](nissan-HR12DDR-no-spark-plugs.logicdata) | Lead-in | No | Plugs removed. [215 RPM](../test_real_nissan_hr.cpp). |
| Nissan HR12DDR | 0 | 376 | [nissan-HR12DDR-with-spark-plugs.csv](nissan-HR12DDR-with-spark-plugs.csv)<br>[nissan-HR12DDR-with-spark-plugs.logicdata](nissan-HR12DDR-with-spark-plugs.logicdata) | Lead-in | Unclear | [Decoder reports 528 RPM at the end](../test_real_nissan_hr.cpp) after a trigger error. The full-turn estimate stays lower. |
| Nissan HR12DDR | 234 | 355 | [nissan-HR12DDR-with-spark-plugs-4-seconds.csv](nissan-HR12DDR-with-spark-plugs-4-seconds.csv)<br>[nissan-HR12DDR-with-spark-plugs-4-seconds.logicdata](nissan-HR12DDR-with-spark-plugs-4-seconds.logicdata) | Partial | No | Longer excerpt shows uneven cranking without sustained acceleration. |
| Nissan HR12 | 0 | 203 | [hr12-vvt-in-16s.csv](hr12-vvt-in-16s.csv) | Lead-in | No | Intake cam only. [Ends at 202 RPM](../test_real_nissan_hr_vvt.cpp). |
| Nissan VQ40 | 0 | 243 | [nissan_vq40_cranking-1.csv](nissan_vq40_cranking-1.csv)<br>[nissan_vq40_cranking-1.sal](nissan_vq40_cranking-1.sal)<br>[nissan_vq40_cranking-2.csv](nissan_vq40_cranking-2.csv)<br>[nissan_vq40_cranking-2.sal](nissan_vq40_cranking-2.sal) | Lead-in | No | Byte-identical CSV exports. [Replay ends at 102 RPM](../test_real_cranking_nissan_vq40.cpp). |
| Subaru EJ20G | 0 | 234 / 236 | [subaru_6_7.csv](subaru_6_7.csv)<br>[subaru_6_7.sal](subaru_6_7.sal)<br>[subaru_6_7_crank_first.csv](subaru_6_7_crank_first.csv)<br>[subaru_6_7_wot.csv](subaru_6_7_wot.csv)<br>[subaru_6_7_wot.sal](subaru_6_7_wot.sal)<br>[subaru_6_7_wot_crank_first.csv](subaru_6_7_wot_crank_first.csv) | Lead-in | No | [Normal and wide-open throttle](../test_real_subaru_ej20g.cpp), including reordered columns. First sync around 190 RPM. |
| Subaru EJ20G | 174 / 193 | 243 / 239 | [subaru_6_7_logic_cam_inverted.csv](subaru_6_7_logic_cam_inverted.csv)<br>[subaru_6_7_logic_cam_inverted.sal](subaru_6_7_logic_cam_inverted.sal)<br>[subaru_6_7_wot_logic_cam_inverted.csv](subaru_6_7_wot_logic_cam_inverted.csv)<br>[subaru_6_7_wot_logic_cam_inverted.sal](subaru_6_7_wot_logic_cam_inverted.sal) | Partial | No | Inverted cam captures, including wide-open throttle. Cranking cadence throughout. |
| Suzuki K6A EA21R | 453 / 319 | 506 / 451 | [suzuki-k6a-ea21r-cranking-no-spark-plugs.csv](suzuki-k6a-ea21r-cranking-no-spark-plugs.csv)<br>[suzuki-k6a-ea21r-cranking-no-spark-plugs.logicdata](suzuki-k6a-ea21r-cranking-no-spark-plugs.logicdata)<br>[suzuki-k6a-ea21r-cranking-with-spark-plugs.csv](suzuki-k6a-ea21r-cranking-with-spark-plugs.csv)<br>[suzuki-k6a-ea21r-cranking-with-spark-plugs.logicdata](suzuki-k6a-ea21r-cranking-with-spark-plugs.logicdata) | Partial | No | [With and without plugs](../test_real_suzuki_k6a.cpp). Trimmed CSVs start in motion. Signal noise may inflate the peak. |
| Volkswagen ABA | 0 | 1691 | [nick_1.csv](nick_1.csv)<br>[nick_1.logicdata](nick_1.logicdata) | Lead-in | Yes | [Replay ends at 1,695 RPM](../test_real_volkswagen.cpp). |
| Volkswagen, nick series | 0 | — | [nick_2.logicdata](nick_2.logicdata) | Early | Yes | Primary edge spacing falls about sixfold. Irregular packed edge data prevents a reliable peak estimate. |
| Volkswagen, nick series | 0 | 948 / 952 | [nick_3.logicdata](nick_3.logicdata)<br>[nick_4.logicdata](nick_4.logicdata) | Early | Yes | Primary edge spacing falls about fourfold, then lengthens again. |
| Unidentified, happy series | — | 1365 / 1407 / 1392 | [happy-2.logicdata](happy-2.logicdata)<br>[happy-3n.logicdata](happy-3n.logicdata)<br>[happy.logicdata](happy.logicdata) | Partial | Yes | Assumes 30 teeth per turn. Primary intervals shorten severalfold and remain short. |
| Unidentified, not-great series | — | 1385 / 1390 / 1377 / 1432 / 1389 | [not-great-2.logicdata](not-great-2.logicdata)<br>[not-great-3.logicdata](not-great-3.logicdata)<br>[not-great-4.logicdata](not-great-4.logicdata)<br>[not-great-5n.logicdata](not-great-5n.logicdata)<br>[not-great.logicdata](not-great.logicdata) | Partial | Yes | Assumes 30 teeth per turn. All five show a sustained faster pulse train despite the filenames. |
| Unidentified | — | — | [out-of-battery.logicdata](out-of-battery.logicdata) | Partial | No | Short, slow pulse train. Wheel pattern uncertain. |

## Other cranking candidates

| Engine or capture | Starting RPM | Max RPM | Recordings | Onset | Started? | Evidence |
|---|---:|---:|---|---|---|---|
| Overdwell investigation #6349 | — | — | [6349-huge-overfwell.sr](../../ignition_injection/resources/6349-huge-overfwell.sr)<br>[6349-overdwells-1.5sec-dwell.csv](../../ignition_injection/resources/6349-overdwells-1.5sec-dwell.csv)<br>[6349-overdwells-1.5sec-dwell.sal](../../ignition_injection/resources/6349-overdwells-1.5sec-dwell.sal)<br>[6349-overdwells.sr](../../ignition_injection/resources/6349-overdwells.sr) | Partial | Unclear | The sigrok files show near-steady pulses. The Saleae CSV speeds up. Real engine versus bench source is uncertain. |
| Noisy 36−2 excerpts | 308 / 153 / 48 | 336 / 421 / 81 | [noisy-trigger-1.csv](noisy-trigger-1.csv)<br>[noisy-trigger-2.csv](noisy-trigger-2.csv)<br>[noisy-trigger-3.csv](noisy-trigger-3.csv) | Partial | Unclear | [Replay inputs](../test_real_noisy_trigger.cpp) related to [#6349](../../ignition_injection/resources/readme.md). No reliable first movement or independent start outcome. |

## How to read the estimates

The RPM columns use rising-edge timing in the linked CSV or tooth log when available. For a wheel with N physical teeth, divide 60 by the seconds between rising edges i and i + N. Slide this window one tooth at a time. For a cam signal use 120 and the number of teeth per cam revolution. The 3000GT rows use the cam signal to avoid crank noise. The Citroën estimates assume 145 crank teeth. The Civic K20 calculation skips the initial electrical burst before 1.84 s.

These rounded estimates can differ from first-sync, instantaneous and final RPM in the replay notes. Extra pulses can inflate a peak and gaps can hide one. For the unidentified happy and not-great captures, the long gap repeats every 30 pulses at speed. Their peaks assume one gap per crank revolution. The opening pulses are too irregular to establish starting RPM.

## Scope and exclusions

The raw-only Saleae assessments are inferred from the distribution of primary edge intervals early and late in each capture. They have lower confidence than a replay with an engine-specific RPM check.

Running, revving and coastdown excerpts alone do not establish a start. Examples include `BQS-longer`, `subaru_6_7_rev.csv`, `Citroen-CX-2.5/coastdown.teeth` and [the first Renix log](../test_real_renix_44_2_2.cpp), which already runs at about 1,390 RPM at first sync.
The catalog also excludes generated signals, the minimized `noisy-trigger-min.csv` fragment and analog `trigger_adc_*` voltage samples. See the [resource guide](readme.md) for formats and replay helpers.
