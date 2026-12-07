# UCL riskNet Risk Assessment Draft
**Project:** Smart Instrumented Frisbee for Kinematic Telemetry and UWB Spatial Localization  
**Author / Assessor:** Ayman (3rd Year Undergraduate)  
**Department:** Department of Electronic and Electrical Engineering, UCL  
**Facility / Laboratory:** Project Laboratory (Room 6.12, Malet Place Engineering Building - MPEB)  
**Guidance Document Followed:** *Risk Assessment for the Project Laboratory* (Andrew Moss)

---

## Part 1: Project Background Information (riskNet Header)

| Field Name | Proposed Form Value / Entry | Notes & Rationale |
| :--- | :--- | :--- |
| **1. Is Assessment Confidential?** | **No** | Academic undergraduate project; no confidential military, clinical patient, or commercial IP restrictions. |
| **2. Assessment Start Date** | **Term 1, Week 1** (e.g. 30 September 2024 / current academic start) | Corresponds to Gantt Chart WBS 1.1 start. |
| **3. Assessment End Date** | **Term 2, Week 22** (e.g. 25 April 2025 / end of academic project period) | Covers full lifecycle through Gantt WBS 4.4 completion. |
| **4. Assessment Title** | **3rd Year Project: Smart Instrumented Frisbee with 9-DoF IMU Telemetry and UWB Spatial Tracking** | Descriptive, includes year of study, degree programme context, and exact technical scope. |
| **5. Assessment Outline** | *Individual 3rd-year engineering project focused on developing an instrumented Ultimate Frisbee capable of high-rate kinematic telemetry (up to 7000°/s spin) and 3D spatial flight tracking. The project involves embedded circuit design (6/9-DoF IMU, magnetometer, capacitive touch, UWB transceiver), firmware development in C/C++, chassis and disc enclosure fabrication, benchtop rotational testing, LiPo battery integration, and outdoor flight trials to compare instrumented vs. standard discs.* | Summarises the "why, what, where, and who" as required by riskNet (Max 5000 chars). |
| **6. Area Responsible** | **Faculty of Engineering Sciences** &rarr; **Dept of Electronic & Electrical Eng [E]** &rarr; **All Groups/Units** | Standard UCL departmental hierarchy. |
| **7. Location of Risks** | **MPEB (Malet Place Engineering Building)** + **Fieldwork / External Grounds** | Selects primary campus facility and non-campus field testing. |
| **8. Further Location Info** | • **MPEB Floor 6, Room 6.12 (Project Laboratory)**: Soldering, prototyping, circuit assembly, mechanical fitting, sensor calibration.<br>• **Computer Cluster / Private Study**: Firmware writing, data processing, web app.<br>• **Outdoor Sports Pitch / Open Park (e.g., Regents Park / UCL Sports Ground)**: Aerodynamic flight trials and UWB localization tests. | Lab operating hours: Mon–Fri 09:00–17:00. |
| **9. GM / HG Approval** | **No** | No genetically modified organisms or biological human tissue involved. |
| **10. Documents & Attachments** | • MPEB 6.12 Project Laboratory Code of Practice.<br>• UCL Safety Services DSE Self-Assessment.<br>• LiPo Battery Handling & Storage Safety Sheet.<br>• Manufacturer Component Safety Datasheets (LiPo cells, adhesives). | Standard required attachments. |
| **11. Approvers (Min. 2 Required)** | 1. **Andrew Moss** (Project Laboratory Manager / Safety Officer, 6.12 MPEB)<br>2. **Academic Project Supervisor** (Faculty Member, EEE Dept) | Approvers must be confirmed directly with lab management. |
| **12. Assessors** | **Ayman** (Lead Student Assessor) | Populated with student account details. |
| **13. Distribution List** | Academic Project Supervisor, Project Laboratory Technical Team. | Ensures supervisory oversight. |
| **14. People at Risk** | • **Undergraduates** (Self)<br>• **Fellow Students** (Working in lab 6.12)<br>• **Staff / Lab Technicians**<br>• **Members of the Public / Bystanders** (During outdoor flight tests) | Accurately accounts for indoor lab users and outdoor public. |

---

## Part 2: Activities, Hazards, Consequences, Controls & Risk Levels

The following activities directly map to the 17 deliverables across the 4 phases of your Project Gantt Chart:
1. **Software & Logistics Phase** (WBS 1.1–1.3, 3.1–3.6)
2. **Hardware & Circuit Prototyping Phase** (WBS 2.1–2.3)
3. **Chassis & Enclosure Build Phase** (WBS 2.4)
4. **Power & Battery Management Phase** (Cross-cutting: WBS 2.1, 2.4, 4.1–4.4)
5. **Benchtop Sensor Calibration & Spin Rig Testing Phase** (WBS 4.1–4.2)
6. **Aerodynamic Flight & UWB Localization Field Testing Phase** (WBS 4.3–4.4)

---

### Activity 1: Software Development, Firmware Programming, and Workstation Use
* **Gantt Chart Alignment:** WBS 1.1 (Scope Planning), WBS 1.2–1.3 (Component Sourcing & Logistics), WBS 3.1 (Device Drivers), WBS 3.2 (Signal Processing), WBS 3.3 (FSM), WBS 3.4 (Flash Logging), WBS 3.5 (Web App), WBS 3.6 (UWB Backend).
* **Location:** Room 6.12 MPEB / Computer Cluster / Remote Study.

| Item | Details |
| :--- | :--- |
| **Hazards** | • Display Screen Equipment (DSE) – desktop PC monitors, laptop screens.<br>• Mains electricity supply, multi-way power sockets, and power adapters.<br>• Trailing USB, power, and debug cables around desk area.<br>• Working in close proximity to adjacent laboratory experimental setups. |
| **Consequences & Injuries** | • Eye fatigue, dry eyes, headaches, or migraines from prolonged monitor viewing.<br>• Musculoskeletal disorders, neck stiffness, back pain, and Repetitive Strain Injury (RSI).<br>• Electric shock or short-circuit fire from frayed power cords.<br>• Slips, trips, and falls over trailing computer or debugger wires.<br>• Accidental disturbance or physical injury from adjacent lab experiments. |
| **Existing & Proposed Controls** | • **Systems of Work:** Complete UCL DSE workstation checklist; adjust chair height, lumbar support, and monitor angle to ensure wrists and arms rest horizontally.<br>• **Breaks:** Follow 20-20-20 rule (every 20 mins look 20 ft away for 20 seconds); take 5–10 minute movement breaks every hour.<br>• **Engineering / Housekeeping:** Route all laptop, monitor, and USB debugging cables through cable tidies; inspect equipment for valid annual PAT (Portable Appliance Testing) stickers.<br>• **Lab Awareness:** Maintain clear working space; do not lean over or touch adjacent project setups; report any flickering lights or faulty hardware to lab technicians. |
| **Risk Scoring (HSE Matrix)** | **Severity:** 2 (Minor) &times; **Likelihood:** 1 (Remote) = **Risk Level: 2** (Green) |
| **riskNet Residual Level** | **Level A: Very Low / Trivial** |

---

### Activity 2: Electronic Circuit Assembly, Soldering & Benchtop Hardware Prototyping
* **Gantt Chart Alignment:** WBS 2.1 (Sensor Circuit Design - IMU & Magnetometer, Wks 5–9), WBS 2.2 (UWB Subsystem Circuit Design, Wks 12–13), WBS 2.3 (Capacitive Touch Sensor Layout, Wks 13–14).
* **Location:** Room 6.12 MPEB (Electronics Bench).

| Item | Details |
| :--- | :--- |
| **Hazards** | • Temperature-controlled soldering iron tip heated to 350°C–400°C.<br>• Solder alloy (lead-free RoHS SAC305) and colophony/rosin chemical flux fumes.<br>• Sharp component leads, PCB edges, precision tweezers, and wire flush cutters.<br>• Low-voltage DC bench power supplies, multimeters, and oscilloscopes.<br>• Rapid thermal cooling / spitting flux particles. |
| **Consequences & Injuries** | • Severe contact thermal skin burns from hot iron tip, heated PCB surfaces, or molten solder.<br>• Eye injury from projectile wire cuttings during component lead trimming.<br>• Chemical irritation of eyes, nose, throat, or occupational asthma from flux fume inhalation.<br>• Minor puncture wounds or lacerations from sharp wire trimmings and component pins.<br>• Equipment damage or component blowout from benchtop power supply short circuits. |
| **Existing & Proposed Controls** | • **Engineering Controls:** Mandatory use of benchtop local exhaust ventilation (fume extractor / extraction arm) positioned within 10 cm of the soldering workpiece.<br>• **Safe Equipment Handling:** Always return iron to its insulated safety stand when not actively in hand; never leave iron unattended while powered; use heat-resistant silicone work mats.<br>• **PPE:** Safety glasses / eye protection must be worn continuously when soldering and trimming leads.<br>• **Work Practices:** Direct wire clippings downward into a collection container or catch with a finger/tape to prevent flying debris; clean hands thoroughly after soldering; use current-limited DC supplies set strictly below 5V / 500mA during circuit bring-up. |
| **Risk Scoring (HSE Matrix)** | **Severity:** 2 (Minor) &times; **Likelihood:** 1 (Remote) = **Risk Level: 2** (Green) |
| **riskNet Residual Level** | **Level B: Low / Tolerable** |

---

### Activity 3: Chassis Fabrication, Mechanical Fitting & Frisbee Enclosure Assembly
* **Gantt Chart Alignment:** WBS 2.4 (Chassis & Physical Enclosure Build, Wks 15–16).
* **Location:** Room 6.12 MPEB Mechanical Area / Maker Space.

| Item | Details |
| :--- | :--- |
| **Hazards** | • Hand cutting tools (utility knives, scalpels, deburring blades).<br>• Rotary drilling / grinding tools (Dremel) for plastic modification.<br>• 3D printers (fused deposition modeling - heated nozzles up to 240°C, heated beds 60°C).<br>• Adhesives and bonding agents (cyanoacrylate / superglue, two-part epoxy, hot melt glue guns). |
| **Consequences & Injuries** | • Deep cuts or lacerations to fingers/hands from slips with utility knives or rotating burrs.<br>• Thermal burns from contact with hot glue nozzles (180°C) or 3D printer hot ends.<br>• Eye injury from flying plastic swarf, broken knife tips, or adhesive splashes.<br>• Chemical skin bonding (cyanoacrylate) or allergic contact dermatitis / respiratory irritation from epoxy curing vapors. |
| **Existing & Proposed Controls** | • **Substitution / Elimination:** Maximise additive manufacturing (custom 3D printed clip-in brackets) to eliminate manual knife gouging on the frisbee hull.<br>• **Work Practices:** Always cut on an approved self-healing cutting mat; always direct blade stroke away from the body; secure frisbee workpieces in a vice or clamp (never hold a plastic piece by hand while drilling or Dremeling).<br>• **PPE & Handling:** Wear safety goggles during cutting, drilling, and grinding; wear disposable nitrile gloves when handling two-part epoxy resin; apply adhesives in well-ventilated areas.<br>• **Hot Tools:** Use heat-proof resting stands for hot glue guns; wait until 3D printer bed cools to room temperature before removing printed brackets using flat scraper blades. |
| **Risk Scoring (HSE Matrix)** | **Severity:** 3 (Moderate) &times; **Likelihood:** 1 (Remote) = **Risk Level: 3** (Green) |
| **riskNet Residual Level** | **Level B: Low / Tolerable** |

---

### Activity 4: Lithium-Polymer (LiPo) Battery Integration, Charging & Power Management
* **Gantt Chart Alignment:** Cross-cutting across WBS 2.1 (Hardware bring-up), WBS 2.4 (Chassis), and WBS 4.1–4.4 (Bench & Field Testing).
* **Location:** Room 6.12 MPEB / Lab Battery Charging Station.

| Item | Details |
| :--- | :--- |
| **Hazards** | • High energy-density rechargeable Lithium-Polymer (LiPo) / Lithium-ion pouch cell batteries.<br>• Dedicated USB charging management ICs (e.g., TP4056 / Adafruit LiPo charge controller).<br>• Risk of puncture, crushing, or dynamic impact during frisbee landing/flight.<br>• Electrical short-circuit across exposed battery solder tabs. |
| **Consequences & Injuries** | • Thermal runaway, chemical venting, flare-up fire, or cell explosion.<br>• Inhalation of toxic hydrofluoric acid / organic electrolyte fumes.<br>• Severe contact skin burns from burning electrolyte or molten plastic.<br>• High-current short circuit sparking causing minor burns or fire. |
| **Existing & Proposed Controls** | • **Eliminate / Substitute:** Use only brand-name cells featuring integrated hardware PCM/BMS protection circuits (over-charge, over-discharge, over-current, and short-circuit cutoff).<br>• **Enclosure Design:** Mount the LiPo cell in a centrally balanced, rigid 3D printed enclosure lined with shock-absorbing silicone/EVA foam, preventing structural deformation when the frisbee strikes ground.<br>• **Charging Protocol:** Charge batteries exclusively inside dedicated fire-retardant fiberglass LiPo safety charging bags; charge only on non-combustible metal/tile lab benches under direct supervision during lab hours; never leave charging overnight unattended.<br>• **Inspection & Disposal:** Visually inspect cell before and after every flight for puffing, swelling, dents, or tears. Immediately quarantine any compromised battery in the lab sand bucket / hazardous battery bin. |
| **Risk Scoring (HSE Matrix)** | **Severity:** 3 (Moderate) &times; **Likelihood:** 1 (Remote) = **Risk Level: 3** (Green) |
| **riskNet Residual Level** | **Level B: Low / Tolerable** |

---

### Activity 5: Benchtop Sensor Calibration, Turntable & High-Speed Spin Rig Testing
* **Gantt Chart Alignment:** WBS 4.1 (Sensor Calibration, Wks 4–5), WBS 4.2 (Disc Telemetry Testing - angle, spin, etc., Wks 6–8).
* **Location:** Room 6.12 MPEB (Testing Bench).

| Item | Details |
| :--- | :--- |
| **Hazards** | • Rotating motor rig, high-speed spin test fixture, or manual high-rate rotational turntable (spinning disc up to 7000°/s &approx; 20 rev/s).<br>• Centrifugal force acting on onboard electronic modules, cables, and balancing counterweights.<br>• Detached projectile components in the event of mechanical mounting failure. |
| **Consequences & Injuries** | • Flying debris / projectile impact causing eye or facial injuries.<br>• Bruising, cuts, or skin pinching if fingers contact spinning disc rim.<br>• Entanglement of loose wires, hair, or loose clothing in rotating spindle. |
| **Existing & Proposed Controls** | • **Engineering Controls:** Mount an acrylic / transparent polycarbonate safety barrier / blast shield around the motor-driven spin fixture during high-speed rotational testing.<br>• **Pre-Test Inspection:** Ensure all PCB boards, LiPo battery, and counterweights are firmly bolted and secured with locknuts or high-strength fasteners before spinning; verify dynamic disc balance.<br>• **Systems of Work:** Tie back long hair; remove lanyards, loose jewelry, and baggy sleeves; maintain safe operator clearance during motor spin-up; always isolate motor power before touching the disc.<br>• **Telemetry:** Use onboard non-volatile flash logging or wireless Bluetooth/UWB streaming rather than trailing tethered wires that could snag or whip. |
| **Risk Scoring (HSE Matrix)** | **Severity:** 2 (Minor) &times; **Likelihood:** 1 (Remote) = **Risk Level: 2** (Green) |
| **riskNet Residual Level** | **Level B: Low / Tolerable** |

---

### Activity 6: Aerodynamic Flight Trials, Comparative Disc Tests & Outdoor UWB Localization
* **Gantt Chart Alignment:** WBS 4.3 (Instrumented vs. Regular Frisbee Test, Wks 15–16), WBS 4.4 (UWB Field Test, Wks 16–18).
* **Location:** Outdoor Sports Pitch (e.g., UCL Sports Ground, Regent's Park, or secluded open sports field) or Indoor Sports Hall.

| Item | Details |
| :--- | :--- |
| **Hazards** | • High-velocity flying projectile (175g instrumented frisbee disc thrown at speeds of 10–25 m/s).<br>• UWB spatial localization anchor nodes mounted on perimeter tripods or lighting stands.<br>• Outdoor weather conditions, wet grass, slippery surfaces, and uneven turf.<br>• Pedestrians, park visitors, children, domestic pets, or road traffic in the vicinity. |
| **Consequences & Injuries** | • Blunt impact trauma (bruising, facial lacerations, dental injury) if frisbee hits an unsuspecting bystander or thrower.<br>• Slips, trips, sprains, or falls caused by uneven ground, rabbit holes, or wet grass.<br>• Trip hazards caused by perimeter UWB anchor tripods or securing guy-wires.<br>• Damage to parked vehicles or public property; damage to electronics from rain or wet ground impacts. |
| **Existing & Proposed Controls** | • **Location & Perimeter Selection:** Conduct flight tests strictly in designated sports pitches or open recreation areas with minimum 50m clear throwing corridors, away from public footpaths, roads, and sports spectators.<br>• **Dedicated Safety Spotter:** Always conduct field tests with at least two people: one thrower/catcher and one dedicated safety spotter tasked with scanning the area for incoming pedestrians or pets, immediately calling "HOLD THROW" if anyone approaches within 30m.<br>• **Disc Specifications:** Ensure total weight of the instrumented disc does not exceed standard WFDF / USA Ultimate limits (175g &plusmn; 10g) to prevent elevated kinetic energy; ensure smooth, rounded exterior contours with no sharp protruding sensor pins.<br>• **Tripod Safety:** Use brightly colored high-visibility flags or cones around UWB anchor tripods; weigh down tripod legs with sandbags; keep perimeter anchors away from throw path.<br>• **Footwear & Weather:** Wear supportive athletic footwear with suitable grip; suspend testing immediately in rain, gusting winds (>25 mph), or poor visibility to protect personnel and electronics. |
| **Risk Scoring (HSE Matrix)** | **Severity:** 3 (Moderate) &times; **Likelihood:** 1 (Remote) = **Score: 3** (Green) |
| **riskNet Residual Level** | **Level B: Low / Tolerable** |

---

## Part 3: Summary Matrix for riskNet Submission

| Activity / Task Group | Gantt Milestones | Primary Hazards | Post-Control Severity | Post-Control Likelihood | Score (HSE) | riskNet Level | Status |
| :--- | :--- | :--- | :---: | :---: | :---: | :---: | :---: |
| **1. Workstation & Software** | WBS 1.1–1.3, 3.1–3.6 | DSE, posture, electric shock | 2 (Minor) | 1 (Remote) | **2** (Green) | **A (Very Low)** | Safe |
| **2. Circuit Prototyping & Soldering** | WBS 2.1–2.3 | Soldering iron, rosin fumes, wire trimmings | 2 (Minor) | 1 (Remote) | **2** (Green) | **B (Low)** | Safe |
| **3. Enclosure & Chassis Build** | WBS 2.4 | Hand tools, adhesives, hot glue, drill | 3 (Moderate) | 1 (Remote) | **3** (Green) | **B (Low)** | Safe |
| **4. Battery & Power Management** | Cross-cutting (2.1–4.4) | LiPo thermal runaway, short circuits | 3 (Moderate) | 1 (Remote) | **3** (Green) | **B (Low)** | Safe |
| **5. Sensor Calibration & Spin Rig** | WBS 4.1, 4.2 | High-speed rotation, flying loose parts | 2 (Minor) | 1 (Remote) | **2** (Green) | **B (Low)** | Safe |
| **6. Aerodynamic Flight & UWB Field** | WBS 4.3, 4.4 | High-velocity projectile, tripods, turf | 3 (Moderate) | 1 (Remote) | **3** (Green) | **B (Low)** | Safe |
