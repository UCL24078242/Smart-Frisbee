# UCL riskNet Risk Assessment — Updated Submission Draft (Post-Review Revisions)
**Project:** Smart Instrumented Frisbee with 9-DoF IMU Telemetry  
**Student Assessor:** Ayman (3rd Year Undergraduate)  
**Department:** Department of Electronic and Electrical Engineering, UCL  
**Primary Facilities:**  
- On-Site: Room 6.12 (Project Laboratory, MPEB) & 6th Floor Teaching/Maker Lab  
- Off-Site / Fieldwork: Hyde Park (Open Recreation Fields, London)  
**Reference Document Baseline:** `RA140082/1` updated in response to Assessor Feedback (November 2026)  

---

## Assessor Feedback & Revisions Addressed

| Assessor Feedback Point | Action Taken in this Revision |
| :--- | :--- |
| **1. "Assessment Outline does not give information as to what you intend to do in the locations."** | Restructured the **Assessment Outline** into a concise, location-by-location summary detailing exactly what activities, equipment, and processes take place in each specific on-site and off-site area. |
| **2. "Benchtop Sensor Calibration & High-Speed Rotational Rig Testing, need to state how the spinning disk is contained safely."** | Added comprehensive physical containment specifications: the test rig operates strictly inside a **fully enclosed, shatterproof transparent polycarbonate (Lexan) containment box**; the disc is mechanically clamped with **Nyloc locking nuts**; the rig is **G-clamped to the heavy bench**; and an accessible emergency cutoff switch is provided. |
| **3. "Please add our DSO Roshni as an approver as you will be working out in the field and may need other items covered."** | Added **Roshni (Departmental Safety Officer - DSO)** to the mandatory Approvers list alongside Andrew Moss, Gerald McBrearty, and the Academic Project Supervisor. Fully integrated off-site fieldwork controls (first aid kit, mobile communication, 2-person spotter protocol, dynamic risk assessment). |

---

## Part 1: Background & Administration (riskNet Header)

| Field Name | Updated riskNet Form Value | Notes & Rationale |
| :--- | :--- | :--- |
| **Reference No.** | `RA140082/1` | Existing riskNet record. |
| **Sign-off Status** | **Planning** | Ready for resubmission. |
| **Is Assessment Confidential?** | **No** | Standard undergraduate engineering project. |
| **Assessment Title** | **3rd Year Project: Smart Instrumented Frisbee with 9-DoF IMU Telemetry** | Descriptive, formal academic project title. |
| **Assessment Start Date** | **26/10/2026** | Initial start date. |
| **Review / End Date** | **26/10/2027** | Full academic cycle. |
| **Area Responsible** | **Faculty of Engineering Sciences** &rarr; **Dept of Electronic & Electrical Eng** &rarr; **All Groups/Units** | Standard UCL departmental hierarchy. |
| **Location of Risks** | **On-Site & Off-Site / Fieldwork** | **Must tick both** (covers Lab 6.12 and external testing at Hyde Park). |
| **Building / Room Info** | • **On-Site:** Malet Place Engineering Building (MPEB), Floor 6, Room 6.12 (Project Laboratory). Operating hours: Mon–Fri 09:00–17:00.<br>• **Off-Site / Fieldwork:** Open public recreation ground (Hyde Park, London) for aerodynamic flight trials. | Accurately details both locations. |
| **People at Risk** | • **Undergraduates** (Self)<br>• **Staff / Lab Technicians**<br>• **Fellow Students** (Working in Lab 6.12)<br>• **Members of the Public** (During outdoor flight tests) | Accurately accounts for indoor lab occupants and outdoor park visitors. |
| **Approvers (Min. 3-4)** | 1. **Roshni** (Departmental Safety Officer - DSO, UCL EEE)<br>2. **Mr Andrew Moss** (Project Lab Manager / Deputy DSO, Room 6.12 MPEB)<br>3. **Mr Gerald McBrearty** (Departmental Safety Officer / Technical Staff)<br>4. **Academic Project Supervisor** (Faculty Member, EEE Dept) | **Updated:** Roshni (DSO) added as requested for off-site fieldwork sign-off. |
| **Assessors** | **Hidyatul Khair, Ayman** | Lead student assessor. |

---

### Summarised Assessment Outline (Copy & Paste into riskNet)

> *This 3rd-Year individual engineering project develops an instrumented Ultimate Frisbee for 9-DoF kinematic flight telemetry (measuring speed, wobble, and spin rates up to 7000°/s). Work is divided across the following specific locations:*
>
> *• **Project Laboratory (MPEB Room 6.12):** PCB assembly via hand and reflow soldering under LEV fume extraction; supervised 1S LiPo charging in a fire-retardant bag on non-combustible benches (no overnight charging); benchtop circuit bring-up using PAT-tested instruments; and sensor calibration on a motorized test rig strictly operated inside a shatterproof polycarbonate containment enclosure.*  
> *• **6th Floor Teaching / Maker Lab (MPEB):** 3D printing of the internal protective chassis and sensor mounts under technician supervision.*  
> *• **Computer Clusters / Private Study:** Firmware coding (C/C++), KiCad PCB layout, and Fusion 360 CAD modeling adhering to UCL DSE workstation guidelines.*  
> *• **Off-Site Fieldwork (Hyde Park, London):** Outdoor throw-and-catch aerodynamic flight trials to validate flight telemetry, conducted strictly in pairs with a dedicated safety spotter maintaining a 30-metre public exclusion zone.*

---

## Part 2: Activities, Hazards, Consequences & Controls

---

### Activity 1: Computer based programming and design
* **Description:** Writing microcontroller firmware in C/C++, designing circuit schematics and PCB layouts in KiCad, and 3D modeling the frisbee enclosure in Fusion360 using a lab desktop computer or student laptop.
* **Governing Rules:** `COP_Using_Computers.docx` & `COP_Project_Laboratory_Room 6.12MPEB.docx`.

#### Hazard 1: Display Screen Equipment (Monitor / Laptop Screen) & Ergonomic Setup
* **Potential Consequences:** Eye strain, dry eyes, headaches, blurred vision from screen glare/sun reflection; neck and back stiffness, postural fatigue; Repetitive Strain Injury (RSI) or tenosynovitis in hands/wrists resulting in chronic musculoskeletal pain.
* **Existing Control Measures:**
  1. *Postural Adjustment:* Use an adjustable swivel chair that will not topple over; adjust seat height so elbows and wrists rest horizontally on the desk; position computer monitor directly at eye level with ample room for keyboard and mouse.
  2. *Vision Protection:* Follow the 20-20-20 break rule (every 20 minutes, look 20 feet away for 20 seconds). Adjust screen brightness and contrast; shade windows or adjust screen position so sunlight does not reflect directly off the display.
  3. *Early Intervention:* If experiencing pain in hands, wrists, or neck, stop working immediately, notify the project supervisor, and consult a first aider.
  4. *Lab Operating Hours:* All lab computer work will take place during normal opening hours (09:00–17:00).
* **Residual Risk Level:** Severity: 2 (Minor) &times; Likelihood: 1 (Remote) = **Score: 2 &rarr; Level B (Low / Tolerable)**.

#### Hazard 2: Mains Electricity Supply (240V), Power Adapters & Liquid Spills
* **Potential Consequences:** Electric shock, short-circuit fire, or electrocution from damaged power leads or liquid spills onto live electrical sockets.
* **Existing Control Measures:**
  1. *Visual Checks & PAT:* Visually inspect all mains cables, laptop power bricks, and multi-way strips for fraying or damage before use. Ensure equipment has a valid annual PAT (Portable Appliance Testing) sticker.
  2. *Strict No-Beverage Rule:* Strictly **no cups, mugs, or beverage containers** are permitted on or near computer workstations or electrical equipment (strictly no eating/drinking in Lab 6.12).
  3. *Internal Chassis Protection:* Never attempt to open computer casings or power supplies; contact EEE Computer Support (Room 604) for hardware issues.
  4. *Housekeeping:* Route cables neatly away from walkways and leg areas to eliminate trip hazards.
* **Residual Risk Level:** Severity: 2 (Minor) &times; Likelihood: 1 (Remote) = **Score: 2 &rarr; Level B (Low / Tolerable)**.

---

### Activity 2: PCB Manufacturing
* **Description:** Manufacturing the designed custom sensor PCB by submitting Gerber fabrication files to the departmental laboratory technicians for production.
* **Governing Rules:** `COP_Project_Laboratory_Room 6.12MPEB.docx` & `SOP - Test and measurement equipment.pdf`.

#### Hazard 1: Sharp Edges and Burrs of Raw FR4 Circuit Boards (Post-Fabrication Handling)
* **Potential Consequences:** Contact with rough-cut or routed fiberglass edges, un-sanded break-away breakout tabs ("mouse bites"), or sharp copper trace slivers resulting in finger lacerations and puncture wounds.
* **Existing Control Measures:**
  1. *Technician-Only Fabrication:* PCB milling and chemical etching are performed exclusively by qualified laboratory technicians, eliminating chemical acid bath and mechanical routing hazards for the student.
  2. *Board Inspection & Deburring:* Upon receiving the fabricated PCB, visually inspect edges for sharp burrs or glass-fiber shards.
  3. *Safe Finishing:* Use fine-grit abrasive paper or a light deburring tool over a waste bin to smooth sharp breakout tabs before assembly; wear light work gloves if edges are rough.
* **Residual Risk Level:** Severity: 1 (Negligible) &times; Likelihood: 1 (Remote) = **Score: 1 &rarr; Level A (Very Low / Trivial)**.

---

### Activity 3: PCB Soldering (Hand Soldering & Reflow Oven)
* **Description:** Soldering surface mount (SMD) and through-hole sensor components onto the fabricated PCB using the Metcal hand soldering station and the CIF/Gold-Flow reflow oven in Room 6.12.
* **Governing Rules:** `COP_Performing_Soldering.docx`, `SOP - Soldering with soldering Iron.pdf`, and `SOP - Soldering Reflow Oven.pdf`.

#### Hazard 1: High-Temperature Equipment (Soldering Iron Tip 350°C–400°C, CIF Reflow Oven, Heated Surfaces)
* **Potential Consequences:** Contact thermal burns, skin blistering, or tissue damage from direct contact with the hot iron tip, heated PCB surfaces, or molten solder splashes. Secondary fire hazard if an iron falls onto combustible bench items.
* **Existing Control Measures:**
  1. *Clear Workspace:* Ensure the soldering area is clean, tidy, and completely clear of combustible items (paper, solvent bottles) before turning on equipment.
  2. *Iron Cradle Discipline:* Return the Metcal MX-5200 soldering iron to its insulated safety cradle whenever not actively in hand; never leave an iron powered unattended; turn off equipment immediately after completion.
  3. *"Let It Drop" Rule:* As emphasized in the EEE Soldering COP: **If a soldering iron falls from the bench, let it drop to the floor—DO NOT attempt to catch it.**
  4. *Reflow Oven Handling:* When using the CIF or Gold-flow reflow oven, allow the cycle to finish completely ("END" prompt); always remove the heated PCB using fine tweezers or pliers—**never touch a freshly reflowed PCB with bare hands**. Allow the board to cool on a heat-resistant silicone mat for at least 5 minutes.
  5. *Burn First Aid:* If a burn occurs, cool immediately under running cold water for at least 10 minutes (do not remove early to prevent blistering). Report to the nearest first aider; for severe emergencies, dial **222** on the main lab entrance phone.
* **Residual Risk Level:** Severity: 2 (Minor) &times; Likelihood: 1 (Remote) = **Score: 2 &rarr; Level B (Low / Tolerable)**.

#### Hazard 2: Rosin Flux Fumes, Solder Paste Chemicals (GC10 Paste, MF 300 Flux, R-Tech Wire)
* **Potential Consequences:** Inhalation of heated colophony/rosin flux fumes containing aldehydes/acids causing chemical irritation to eyes, nose, throat, or occupational asthma attacks. Ingestion or skin absorption of toxic chemical residues and heavy metals from unwashed hands.
* **Existing Control Measures:**
  1. *Mandatory Local Exhaust Ventilation (LEV):* Solder strictly under the **Bofa fume extraction system (V250 dual extract / AD 350)** with the extraction nozzle sited within 10 cm directly above the joint. Fans blowing fumes away are strictly prohibited.
  2. *No Lone Working:* Never solder when alone in the lab; ensure fellow students or technicians are present to assist in an emergency.
  3. *Chemical Storage:* Solder paste (GC10) must be stored in the dedicated laboratory chemical refrigerator (strictly no food or drink permitted in the lab fridge). Allow paste to reach room temperature before application.
  4. *PPE & Hygiene:* Wear safety glasses continuously to protect against molten solder spits and flying clipped leads. Wear disposable nitrile gloves when applying solder paste with the stencil scraper.
  5. *Post-Task Cleanup:* Clean the workstation with paper towels and Isopropyl Alcohol (IPA) to remove flux/paste residue; dispose of contaminated wipes and gloves in designated chemical waste bins; thoroughly wash hands with soap and warm water immediately after soldering.
* **Residual Risk Level:** Severity: 2 (Minor) &times; Likelihood: 1 (Remote) = **Score: 2 &rarr; Level B (Low / Tolerable)**.

---

### Activity 4: Fabrication of enclosure via 3D printing
* **Description:** 3D printing the frisbee center chassis and sensor protective enclosure in PLA/PETG using the teaching laboratory 3D printers, followed by support removal and mechanical fitting.
* **Governing Rules:** `SOP - 3D Printing.pdf` & `COP_Project_Laboratory_Room 6.12MPEB.docx`.

#### Hazard 1: High-Temperature Components (Hotend Nozzle up to 240°C & Heated Bed 60°C)
* **Potential Consequences:** Contact thermal skin burns or blisters from touching the heated hotend nozzle or heated print bed.
* **Existing Control Measures:**
  1. *Technician-Supervised Operation:* 3D printing on the Bambu 3D printers is performed in the designated printing area under the direct supervision of laboratory technicians.
  2. *Enclosure Interlock:* Keep the printer door closed during operation; do not reach into the machine while axes are moving or hot.
  3. *Cooling Period:* Allow the heated bed to return to room temperature before opening the enclosure; remove the finished part carefully using a flat scraper blade.
* **Residual Risk Level:** Severity: 1 (Negligible) &times; Likelihood: 1 (Remote) = **Score: 1 &rarr; Level A (Very Low / Trivial)**.

#### Hazard 2: Polymer Fumes and Mechanical Post-Processing Burrs
* **Potential Consequences:** Mild respiratory irritation from heated filament emissions; finger cuts/scratches from sharp support breakaway edges or slipping scrapers.
* **Existing Control Measures:**
  1. *Fume Extraction:* Bambu printers are operated strictly with the Bofa fume extraction system connected and running.
  2. *Mechanical Finishing:* Remove 3D print support structures using fine pliers or deburring tools, always directing the tool away from the body; light sanding over a waste container to smooth sharp plastic edges.
* **Residual Risk Level:** Severity: 1 (Negligible) &times; Likelihood: 1 (Remote) = **Score: 1 &rarr; Level A (Very Low / Trivial)**.

---

### Activity 5: Benchtop Sensor Calibration & Rotational Rig Testing
* **Description:** Mounting the instrumented frisbee onto a motorized benchtop rotational calibration rig in Room 6.12 to calibrate the 9-DoF IMU gyroscopes, verify spin rate estimation, and record telemetry data under controlled rotation.
* **Governing Rules:** `COP_Project_Laboratory_Room 6.12MPEB.docx` & `SOP - Test and measurement equipment.pdf`.

#### Hazard 1: Rotating Frisbee Disc, Centrifugal Forces & Projectile Detachment
* **Potential Consequences:** Detachment of mounting screws, electronic modules, or balance weights under rotational acceleration; physical impact or eye injuries from detached components; contact injury if hands or fingers strike the rotating disc.
* **Existing Control Measures (Addressing Assessor Feedback on Safe Containment):**
  1. ***Physical Shatterproof Polycarbonate Containment Enclosure:*** *The motorized rotating test rig and mounted frisbee operate strictly inside a purpose-built, fully enclosed, transparent polycarbonate (Lexan) containment box / protective shield. The containment box completely surrounds the spinning disk on all sides and above, providing robust physical containment capable of trapping any detached components or debris.*  
  2. ***Strict Containment Interlock / Operational Protocol:*** *Motor power is NEVER applied while the containment enclosure is open. The operator must verify the containment lid/door is latched shut prior to energizing the motor.*  
  3. ***Positive Mechanical Clamping & Locking Fasteners:*** *The frisbee is firmly secured to the motor drive hub using a central clamping hub fastened with high-strength Nyloc locking nuts and Loctite threadlocker to prevent loosening under vibration or rotational acceleration.*  
  4. ***Benchtop Clamping:*** *The base of the entire test rig is clamped rigidly to the heavy lab workbench using heavy-duty G-clamps to prevent walking, tipping, or vibration.*  
  5. ***Emergency Power Cutoff:*** *The motor is powered via a bench DC power supply situated immediately outside the containment box with an accessible master emergency output switch, and configured with a low hardware current limit (<1.5A).*  
  6. ***Zero Trailing Leads:*** *Strictly no tethered USB or debugging cables connected during rotation. Data is logged to onboard non-volatile flash memory or streamed wirelessly via Bluetooth.*  
  7. ***PPE:*** *Impact-rated safety goggles/glasses must be worn by the operator during all rotational testing.*
* **Residual Risk Level:** Severity: 2 (Minor) &times; Likelihood: 1 (Remote with full physical containment) = **Score: 2 &rarr; Level B (Low / Tolerable)**.

#### Hazard 2: Mechanical Entanglement & Pinch Points
* **Potential Consequences:** Entanglement of loose hair, clothing, or lanyards in motor shaft or drive belts; finger pinch in motor gears/pulleys.
* **Existing Control Measures:**
  1. *Drive Guarding:* All motor pulleys and drive belts are fully enclosed by 3D printed mechanical guards.
  2. *Dress Code:* Long hair must be tied back; lanyards, loose jewelry, and baggy sleeves must be removed prior to working near the rig.
  3. *Power Isolation:* Motor power is isolated and rotation allowed to come to a complete standstill before opening the containment enclosure to touch or remove the disc.
* **Residual Risk Level:** Severity: 2 (Minor) &times; Likelihood: 1 (Remote) = **Score: 2 &rarr; Level B (Low / Tolerable)**.

---

### Activity 6: Outdoor disc testing (Aerodynamic Flight Trials at Hyde Park)
* **Description:** Conducting outdoor flight trials of the instrumented frisbee in an open recreation area (Hyde Park, London) to test real-world aerodynamic flight stability, attitude tracking, and telemetry under actual throw-and-catch flight conditions.
* **Governing Rules:** UCL Off-Site Fieldwork Policy & Safety Services Guidance.

#### Hazard 1: High-Velocity Flying Projectile (Frisbee Disc Impact)
* **Potential Consequences:** Blunt impact trauma, contusions, facial/eye injury, or concussion if a thrown disc strikes a member of the public, pedestrian, dog, or fellow student. Secondary property damage to park structures or parked vehicles.
* **Existing Control Measures:**
  1. ***Two-Person Protocol with Dedicated Safety Spotter:*** *All outdoor flight testing is conducted strictly in pairs. One student acts as the thrower/catcher, while the second student serves as a dedicated, active safety spotter whose sole responsibility is to scan 360° around the flight corridor.*
  2. ***360° Safety Exclusion Zone & "HOLD THROW" Callout:*** *A clear 30-metre exclusion zone is maintained around the throwing corridor. If any pedestrian, jogger, cyclist, or dog enters within 30 metres, the spotter immediately calls "HOLD THROW", and all throwing ceases immediately until the area is completely clear.*
  3. ***Isolated Zone Selection:*** *Trials will take place strictly within designated, flat, open recreation sports fields in Hyde Park with a minimum clear corridor of 50 metres, located well away from public footpaths, congested areas, roads, and playgrounds.*
  4. ***Standard Disc Weight & Smooth Contours:*** *The instrumented disc adheres to standard WFDF / USA Ultimate specifications (175g ± 10g) with all electronic components recessed completely flush inside the central 3D-printed hub (no protruding pins, sharp edges, or external brackets) to maintain standard aerodynamic weight and limit kinetic impact energy.*
  5. ***Weather & Visibility Limits:*** *Testing is conducted strictly during daylight hours under dry, low-to-moderate wind conditions (<15 mph). Testing is immediately cancelled if rain, fog, or high wind occurs.*
  6. ***Field Safety Equipment & Communication:*** *Students carry a fully charged mobile phone for emergencies and a standard first aid travel kit. In the event of an emergency, call 999 and notify the UCL EEE DSO (Roshni).*
* **Residual Risk Level:** Severity: 3 (Moderate) &times; Likelihood: 1 (Remote with 2-person spotter and 30m exclusion) = **Score: 3 &rarr; Level B (Low / Tolerable)**.

#### Hazard 2: Slips, Trips, and Environmental Hazards on Turf
* **Potential Consequences:** Ankle sprains, muscle strains, or bruising from slipping on wet grass or stepping into uneven ground/holes.
* **Existing Control Measures:**
  1. Perform a pre-test walkthrough of the selected throwing area to check for holes, tree roots, broken glass, or animal debris.
  2. Wear supportive athletic shoes with non-slip soles; cancel testing in rain, snow, or muddy conditions.
* **Residual Risk Level:** Severity: 2 (Minor) &times; Likelihood: 1 (Remote) = **Score: 2 &rarr; Level B (Low / Tolerable)**.

---

### Activity 7: LiPo Battery Safety and Usage
* **Description:** Sourcing, installing, charging, and operating a 1S 3.7V LiPo rechargeable battery (HPL402323-2C) inside the frisbee enclosure to power the microcontroller and IMU sensor subsystem.
* **Governing Rules:** `COP_Project_Laboratory_Room 6.12MPEB.docx` & Manufacturer HPL402323-2C Safety Datasheet.

#### Hazard 1: Mechanical Impact & Puncture from Disc Landings
* **Potential Consequences:** Pouch rupture, separator tearing, internal short-circuit, pouch swelling ("pillowing"), or thermal runaway with self-sustaining jet fire ($>800^\circ\text{C}$) and severe contact burns.
* **Existing Control Measures:**
  1. *Built-in Hardware PCM:* The battery selected (**HPL402323-2C**) features an integrated factory **Protection Circuit Module (PCM)** welded to the terminals, providing autonomous cutoff against over-current, short-circuit, and under-voltage.
  2. *Shock-Absorbing Rigid Enclosure:* The cell is securely housed within a rigid 3D-printed enclosure mounted at the central hub of the frisbee, lined with high-density EVA foam / silicone cushioning to absorb deceleration shock upon ground impact.
  3. *Visual Inspection Routine:* Inspect the battery before and after every flight. If any swelling, indentation, punctures, or sweet chemical odors are detected, immediately remove the cell from service and quarantine it in the laboratory **metal sand bucket**.
* **Residual Risk Level:** Severity: 3 (Moderate) &times; Likelihood: 1 (Remote with PCM and rigid foam enclosure) = **Score: 3 &rarr; Level B (Low / Tolerable)**.

#### Hazard 2: Improper Charging (Overcharging, Overcurrent, Unregulated Power Supply)
* **Potential Consequences:** Lithium plating and dendrite growth, internal separator puncture, violent pouch rupture, high-temperature flare fire, and emission of toxic hydrofluoric acid ($\text{HF}$) and carbon monoxide ($\text{CO}$) fumes.
* **Existing Control Measures:**
  1. *Dedicated CC/CV Charge Management IC:* The battery is charged exclusively through a dedicated **Microchip MCP73831** charge controller IC enforcing a strict Constant-Current / Constant-Voltage profile clamped to $4.20\text{V} \pm 0.75\%$, with current hardware-limited via $R_{PROG}$ to $\le 1\text{C}$ ($250\text{--}400\text{ mA}$). It is never connected directly to a raw 5V DC or USB rail.
  2. *Fire-Retardant LiPo Bag:* All battery charging must take place inside a certified, fire-retardant fiberglass **LiPo Safe Charging Bag**.
  3. *Non-Combustible Lab Surface:* Position the charging setup on a metal, tile, or anti-static stone workbench in Room 6.12 (never on wooden desks, paper notebooks, or cutting mats).
  4. *Zero Unattended Charging:* In compliance with Lab 6.12 rules, charging is permitted only during normal operating hours (09:00–17:00) under active student supervision. **Overnight or unattended charging is strictly prohibited.**
  5. *Emergency Response:* In the event of a flare-up, do not use water; smother with the lab dry powder extinguisher, fire blanket, or metal sand bucket. Dial **222** on the main entrance phone in an emergency.
* **Residual Risk Level:** Severity: 3 (Moderate) &times; Likelihood: 1 (Remote with MCP73831, LiPo bag, non-combustible bench, and supervision) = **Score: 3 &rarr; Level B (Low / Tolerable)**.

---

## Part 3: Summary Matrix for riskNet Submission

| No. | Activity Title | Primary Location | Residual Severity | Residual Likelihood | Score | riskNet Level |
| :---: | :--- | :--- | :---: | :---: | :---: | :---: |
| **1** | Computer based programming and design | Lab 6.12 / Study | 2 (Minor) | 1 (Remote) | **2** | **Level B (Low)** |
| **2** | PCB Manufacturing | Lab 6.12 | 1 (Negligible) | 1 (Remote) | **1** | **Level A (Very Low)** |
| **3** | PCB Soldering | Lab 6.12 (Metcal/Reflow) | 2 (Minor) | 1 (Remote) | **2** | **Level B (Low)** |
| **4** | Fabrication of enclosure via 3D printing | 6th Floor Teaching Lab | 1 (Negligible) | 1 (Remote) | **1** | **Level A (Very Low)** |
| **5** | Benchtop Sensor Calibration & Rotational Rig Testing | Lab 6.12 (Containment Box) | 2 (Minor) | 1 (Remote) | **2** | **Level B (Low)** |
| **6** | Outdoor disc testing | Off-Site (Hyde Park) | 3 (Moderate) | 1 (Remote) | **3** | **Level B (Low)** |
| **7** | LiPo Battery Safety and Usage | Lab 6.12 (LiPo Bag) | 3 (Moderate) | 1 (Remote) | **3** | **Level B (Low)** |
