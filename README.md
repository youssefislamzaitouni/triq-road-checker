# Triq

Triq is a web application that checks your road before you leave home.
Enter your trip, and it shows the potholes, accidents, roadworks, floods and obstacles reported on the way, and suggests the best route.

## Live Demo

🚀 **Try the application here:**
[Open Triq](https://youssefislamzaitouni.github.io/triq-road-checker/)

The live demo runs only in your browser, so your reports stay on your device. Accounts, shared reports and pothole detection in photos are in the full Java version.

## Demo

A quick preview of Triq in action, on a real trip from Casablanca to Rabat. The reports marked "Example" are invented for the demo.

![Triq Demo](demo.gif)

## Features

* Route comparison, with an estimated delay for the problems on each road
* Problems listed in driving order ("Accident, after 5.8 km, 14 min ago")
* User accounts (sign up / sign in)
* Problem reports on the map, with an optional photo
* Pothole detection in photos with OpenCV, or a YOLO model once one is trained
* "Still there" and "Gone" votes, one per person, to keep the map up to date
* Saved trips, checked again with one click
* Desktop pothole detector for photos, videos and the webcam

## Technologies Used

* Java 21
* OpenCV
* PostgreSQL / H2
* HTML / CSS / JavaScript
* Leaflet, OpenStreetMap and OSRM
* Maven, JUnit
* Docker

## Project Structure

```
src/main/java/       → server, accounts, database, pothole detector
src/main/resources/  → web page (map)
src/test/            → tests
training/            → notebook to train the YOLO model
images/              → screenshots
docs/                → live demo for GitHub Pages
run.bat              → starts Triq on Windows
Dockerfile           → runs Triq as a public server
```

## Screenshots

### Compare the routes
![Routes](images/route.png)

### Problems on the way
![Problems](images/problems.png)

### Details of a problem
![Details](images/details.png)

### Create an account
![Account](images/account.png)

## How the map works

```
browser (Leaflet map)  <->  WebServer (Java, port 8080)  ->  RouteChecker, Accounts, HazardStore, PotholeDetector
                                                          |
                                                          +-> H2 file (your computer) or PostgreSQL (online)
        |
        +-> OpenStreetMap (map, place search) and OSRM (routes)
```

| Class | Role |
|---|---|
| `web.WebServer` | Serves the page and the API, with the HTTP server included in the JDK |
| `web.RouteChecker` | Finds the reports within 35 m of a route and orders them |
| `web.HazardStore` | Reports, photos and votes in the database |
| `web.Accounts` | Sign up, sign in, sessions. Passwords are stored as PBKDF2 hashes |
| `web.Database` | Connects to H2 or PostgreSQL and creates the tables |
| `web.Samples` | The example reports, seen only by the visitor who asked and never saved |
| `web.Hazard` | One report: type, position, level, lifetime |

**Limitations:** reports come only from people using the app, there is no official accident feed. The delays are
estimates. OSRM and OpenStreetMap are free shared services meant for light use, so a big public launch needs its own servers for them.
There is no "forgot my password" yet, because accounts have no e-mail address.

## Run it

1. Open IntelliJ, go to **File > Open**, and pick this folder (`PotholeDetector`). It's a Maven project, so IntelliJ downloads OpenCV for you.
2. Set the Project SDK to your JDK (21 or newer) under **File > Project Structure**.
3. Run `ma.emsi.triq.Main`, or double-click `run.bat`.
   - With no arguments it starts the map and opens it in its own window. You need an internet connection.
   - With `--detector` it opens the detector window. Click **Demo** to test right away on a synthetic road, or drop a photo or video on the window.
   - With `road.jpg [out.jpg]` as arguments it runs in command-line mode and writes an annotated image and a CSV.
   - `--model models/best.onnx road.jpg` does the same with a YOLO model.
   - `--eval dataset/test --model models/best.onnx` compares both detectors on labelled images.
4. Run the tests with `mvn test`, or right-click `src/test/java` and choose **Run Tests**.

OpenCV comes from `org.openpnp:opencv`, which bundles the native DLLs, so you don't install anything by hand.

## Put it online

Started on your computer, only that computer can open Triq. To let everyone share the same reports, for free:

1. Put this project in a GitHub repository.
2. On [neon.com](https://neon.com), create a project and copy its connection string (`postgresql://...`). This is the
   database. The string contains the password, so never put it in the code or on GitHub.
3. On [render.com](https://render.com), choose **New > Blueprint** and pick the repository. It reads `render.yaml` and
   asks for `DATABASE_URL`: paste the string there.
4. Wait for the build, then open the address Render gives you. The tables are created at the first start.

The free Render server sleeps after 15 minutes without visitors, and the next visit then takes about a minute.
Render also has a free database, but it expires after 30 days, that is why this uses Neon.

To run the web tests on PostgreSQL, set `TRIQ_TEST_DB` to the address of an empty database and run `mvn test`.

## How the pothole detector works (phase 1: classical computer vision)

```
image -> crop road region -> grayscale -> CLAHE -> Gaussian blur
      -> adaptive threshold at two scales (near + far) -> morphology open/close
      -> contours -> filter (area, solidity, aspect ratio)
      -> score (lighter road on every side) -> severity
```

| Class | Role |
|---|---|
| `core.Detector` | Interface shared by both detectors |
| `core.YoloPotholeDetector` | Runs a YOLOv8 ONNX model with OpenCV DNN |
| `eval.Evaluator` | Precision, recall, F1 and AP50 on a YOLO-format dataset |
| `core.PotholeDetector` | The classical pipeline: `detect()` and `annotate()` |
| `core.DetectorConfig` | All thresholds in one place (some are tunable with sliders in the GUI) |
| `core.Detection` / `Severity` | Result record, with LOW / MEDIUM / HIGH based on size |
| `core.PotholeTracker` | Follows potholes through a video so each one is counted once |
| `ui.MainWindow` | Main window: sources, results, settings, export |
| `ui.VideoPlayer` | Plays a video or the webcam at real speed, with pause and seek |
| `ui.ImageView` / `Theme` | Picture with its boxes, and the custom look |
| `io.ReportExporter` | CSV report |
| `util.SampleImageGenerator` | Synthetic road with potholes, for the demo and tests |

**Limitations to mention in your report:** shadows, wet patches, oil stains and dark asphalt repairs can cause false positives, and lighting changes affect the thresholds. That's why phase 2 adds deep learning.

## Phase 2: YOLO

1. Download a pothole dataset in YOLOv8 format, for example [this one](https://universe.roboflow.com/yoloteam/potholedetectionyolov8-11c1w/dataset/1).
2. Open `training/train_yolo.ipynb` in Google Colab, choose a GPU runtime and run the cells. It downloads `best.onnx`.
3. Put `best.onnx` in a `models` folder in this project.
4. Start the app: it loads `models/best.onnx` by itself. Use the **Classical** and **YOLO** buttons to switch.
5. For the report, run `--eval` on the test split to get precision, recall, F1, AP50 and speed for both.

## Roadmap

- [x] Phase 1: classical OpenCV pipeline, GUI, CSV export, unit tests
- [ ] Get a real dataset: search Kaggle or Roboflow for "pothole detection dataset" (YOLO format)
- [x] Phase 2 code: `YoloPotholeDetector`, model loading in the GUI, training notebook
- [ ] Train the model in Colab and add `best.onnx`
- [x] Evaluation tool (`--eval`)
- [ ] Run it on the test set and compare classical vs. YOLO
- [x] Map with reports, route check and saved trips
- [x] Accounts, a database (H2 or PostgreSQL) and everything needed for a public server
- [ ] Put it online (steps above)
- [ ] Alerts before a saved trip, and a phone version

## Author

- Youssef Islam Zaitouni

4IIR student project, EMSI Morocco.

## License

This project is for educational purposes.
