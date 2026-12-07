# Android App Framework

Course: Third Year Project  (https://app.notion.com/p/Third-Year-Project-3f118b9b898d809f841ed7e6e5be23b7?pvs=21)
Confidence: Not Confident
Last Edited: December 6, 2026 6:10 PM

Recieves raw data from esp32 

1. Processing
    1. Determine the start and end of each throw based on the accellerometer reading (the first peak would be the release the highest peak after that would be when the disc is caught or falls)
    2. Seperate the data into it’s own individual throws (include the first second before the release)
    3. Perform integration on the accelerometer data to obtain speed data of each flight/throws 
        1. calculate average speed of flight 
    4. Perform double integration on acceleromter data to obtain spatial data of each throw’s wind up
    5. Perform 3D quartenion on the gyroscope output to obtain disc pitch, yaw and roll
        1. Obtain disc rpm from gyrscope output
    6. Use *Study on Improved Flight Coefficient Estimation and Trajectory Analysis of a Flying Disc through Onboard Magnetometer Measurements* method to obtain disc rpm from magnetometer output 
2. Visualisation 
    1. Create a graph for accelertation labelling the wind up window, release point and catch/landing point
    2. create a graph including both the rpm from the magnetometer and gyroscope 
    3. create a graph of the disc’s angle throughout the flight
3. Data export 
    1. Create 2 sections, full sections (both processed and raw data - option to download them seperately) and individual throws