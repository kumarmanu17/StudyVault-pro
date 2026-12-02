# StudyVault Pro – Final Development Report

## 1. Project Introduction

**StudyVault Pro – Smart LAN-Based Academic Resource Sharing and Resumable File Transfer System** is a command-line Java Computer Networks application developed across nine incremental stages. Using pure Java TCP/IP sockets (`ServerSocket` and `Socket`), a central server shares academic resources stored in `ServerFiles/`—such as Computer Networks notes, Java lab programs, question banks, and PDFs—with multiple simultaneous terminal clients over localhost or a local Wi-Fi/LAN network.

---

## 2. Problem Statement

Students sharing study materials over a local network often rely on ad-hoc USB drives, chat apps, or fragile file transfers that fail silently when Wi-Fi drops, corrupt partial downloads, cannot verify whether a downloaded file matches the original, or block when multiple classmates download at the same time. StudyVault Pro solves these problems cleanly in the terminal without web frameworks, GUIs, databases, or third-party dependencies.

---

## 3. Objectives

- Establish reliable TCP client-server communication on port `5003` using `ServerSocket` and `Socket`.
- Provide terminal-based file browsing (`LIST`) and case-insensitive searching (`SEARCH`).
- Transfer both text and binary files (`DOWNLOAD`) safely into the client's `Downloads/` directory while blocking path-traversal attacks outside `ServerFiles/`.
- Support multiple simultaneous clients concurrently using Java multithreading (`ClientHandler` + `ExecutorService`).
- Display a live terminal download progress bar using carriage-return updates.
- Enable resumable downloads via `.part` partial files, `RandomAccessFile` seeking, and file-version validation.
- Verify end-to-end file integrity using SHA-256 (`MessageDigest`).
- Persist verified download records locally in `DownloadHistory.txt`.

---

## 4. Software and Hardware Requirements

### Software Requirements
- **OS:** Windows 10 / 11 (Windows CMD or VS Code Integrated Terminal)
- **JDK:** Java Development Kit (`javac` / `java` — tested on JDK `26.0.1`)
- **Libraries:** Standard Java SE API only (`java.io`, `java.net`, `java.nio.file`, `java.security`, `java.time`, `java.util.concurrent`)

### Hardware Requirements
- Standard PC/laptop (minimum 2 GB RAM, 100 MB free disk space)
- Local Wi-Fi/LAN adapter (for multi-device LAN use) or loopback interface (`127.0.0.1`)

---

## 5. Technologies Used

- **Language:** Java (no Python, JavaScript, HTML/CSS, or external frameworks)
- **Networking:** TCP/IP (`java.net.ServerSocket`, `java.net.Socket`, `java.net.InetAddress`)
- **Streaming & Random Access:** `DataInputStream`, `DataOutputStream`, `BufferedInputStream`, `BufferedOutputStream`, `RandomAccessFile`
- **Concurrency:** `java.util.concurrent.ExecutorService`, `Executors.newFixedThreadPool(10)`, `AtomicInteger`
- **Security & Integrity:** `java.nio.file.Path` normalization, `java.security.MessageDigest` (`SHA-256`)
- **Persistence:** Plain local files (`DownloadHistory.txt`, `.part`, `.part.meta`)—no database

---

## 6. TCP Client-Server Architecture

StudyVault Pro follows a **centralized client-server TCP model** on port `5003`:
1. `Server` binds a `ServerSocket` to port `5003` and waits in `accept()`.
2. Each incoming TCP connection is handed to a dedicated `ClientHandler` running inside a bounded thread pool (`10` worker threads).
3. Each client maintains a persistent TCP connection and uses a structured `DataInputStream` / `DataOutputStream` protocol (`LIST`, `SEARCH`, `DOWNLOAD`, `EXIT`).
4. `ServerFiles/` is strictly read-only for clients; `Downloads/` and `DownloadHistory.txt` live locally on the client side.

---

## 7. System Architecture Diagram

```mermaid
flowchart TD
    C1["Client 1 (CMD / Terminal)"] -->|"TCP Port 5003"| S["Server.java (ServerSocket)"]
    C2["Client 2 (CMD / Terminal)"] -->|"TCP Port 5003"| S
    C3["Client 3 (CMD / Terminal)"] -->|"TCP Port 5003"| S

    S -->|"ExecutorService (Fixed Pool = 10)"| H1["ClientHandler #1"]
    S -->|"ExecutorService (Fixed Pool = 10)"| H2["ClientHandler #2"]
    S -->|"ExecutorService (Fixed Pool = 10)"| H3["ClientHandler #3"]

    H1 -->|"LIST / SEARCH / RandomAccessFile + SHA-256"| SF["ServerFiles/ (Read-Only)"]
    H2 -->|"LIST / SEARCH / RandomAccessFile + SHA-256"| SF
    H3 -->|"LIST / SEARCH / RandomAccessFile + SHA-256"| SF

    C1 -->|"Save .part & Final File"| DL["Downloads/"]
    C1 -->|"Append Verified Record"| DH["DownloadHistory.txt"]
```

---

## 8. Explanation of Each Java File

1. **`Server.java`**:
   - Ensures `ServerFiles/` (resolved relative to `Server.class` via `resolveApplicationBaseDir()`) exists, opens `ServerSocket(5003)`, prints the local LAN IP and port, creates a bounded `ExecutorService` (`MAX_CONCURRENT_CLIENTS = 10`), tracks client IDs and active counts with `AtomicInteger`, and dispatches every accepted `Socket` to a `ClientHandler`.
2. **`ClientHandler.java`**:
   - Implements `Runnable` for a single connected client with independent `DataInputStream` and `DataOutputStream`.
   - Processes `LIST`, `SEARCH` (case-insensitive), `DOWNLOAD` (path-traversal validation, consistent `FileSnapshot` with size + mtime + SHA-256, `RandomAccessFile.seek(resumeOffset)`, and chunked byte streaming), and `EXIT`.
3. **`Client.java`**:
   - Prompts for server IP/port via `Scanner`, connects via `Socket`, and runs the 5-option terminal menu (`1` View available files, `2` Search files, `3` Download a file, `4` View download history, `5` Exit).
   - Saves downloaded files (and `.part` / `.part.meta` partial files) automatically into the user's Windows Downloads folder (`System.getProperty("user.home") + "\\Downloads"`), creating the directory/file automatically without manual setup, while storing `DownloadHistory.txt` in the application base folder (`resolveApplicationBaseDir()`).
   - Handles overwrite confirmation, `.part` / `.part.meta` resume detection, live `\r` progress bar, `MessageDigest` SHA-256 verification, atomic `moveWithRetry`, and `DownloadHistory.txt` appending/viewing.

---

## 9. Explanation of All Major Features

- **Terminal Menu & Input Validation:** Rejects empty filenames, empty search keywords, out-of-range ports, and invalid menu numbers cleanly.
- **File Listing (`LIST`) & Search (`SEARCH`):** Lists sorted regular files in `ServerFiles/` with exact byte sizes and filters filenames case-insensitively.
- **Binary-Safe File Transfer:** Uses raw `byte[4096]` buffers over `DataOutputStream`/`DataInputStream` so `.txt`, `.pdf`, and binary files transfer without encoding corruption.
- **Path Traversal Prevention:** Rejects `..`, `/`, `\`, `:`, and null characters, and verifies `serverFilesRoot.resolve(name).normalize().startsWith(serverFilesRoot)`.
- **Live Terminal Progress Bar:** Redraws a single line via `\r` showing `[############--------] 60%  Downloaded: ... / ...`, capping in-progress display at `99%` and showing `100%` only after SHA-256 verification and file saving succeed.
- **Download History (`DownloadHistory.txt`):** Automatically creates `DownloadHistory.txt` on first verified `SUCCESS` download and appends `Filename`, `Date`, `Size`, `SHA-256`, and `Status: SUCCESS` without altering prior records. Failed, missing, or interrupted downloads are never logged as `SUCCESS`.

---

## 10. How Multithreading Works

When `Server.accept()` returns a `Socket`, `Server` does **not** process commands on the main thread. Instead, it submits a new `ClientHandler` instance to `Executors.newFixedThreadPool(10)` and immediately loops back to `accept()`. Because every `ClientHandler` owns its own socket streams, local `byte[4096]` buffer, and read-only `RandomAccessFile`, slow downloads or abrupt disconnections on one client thread never block or crash other active clients.

---

## 11. How Resumable Downloading Works

1. Incomplete downloads write to `Downloads/<filename>.part`, while `Downloads/<filename>.part.meta` records the server's version token (`size:lastModifiedMillis:sha256`).
2. If interrupted, `.part` and `.part.meta` remain on disk.
3. When the user requests the same file again, `Client` reads `.part`'s byte length (`resumeOffset`) and sends `DOWNLOAD`, `filename`, `resumeOffset`, `expectedVersion`.
4. `ClientHandler` validates `0 <= resumeOffset <= fileSize` and verifies `serverVersion.equals(expectedVersion)`.
   - If valid, the server responds `RESUME_OK`, seeks with `RandomAccessFile.seek(resumeOffset)`, and sends only `fileSize - resumeOffset` remaining bytes.
   - If the server file changed, the server returns `VERSION_MISMATCH`, and the client discards the stale `.part` file and offers a clean restart from byte `0`.
5. Only after all bytes arrive and SHA-256 passes does the client rename `.part` to the final filename and delete `.part.meta`.

---

## 12. SHA-256 Verification Explanation

Before streaming bytes, `ClientHandler.captureConsistentSnapshot` computes the SHA-256 digest of the source file using `MessageDigest.getInstance("SHA-256")` while confirming file size and timestamp stay unchanged during hashing. The server sends this 64-character lowercase hex digest to the client. After the client finishes writing `.part` (whether fresh or resumed), `Client` hashes the **entire** `.part` file from byte `0` to end and compares `Expected SHA-256` against `Actual SHA-256`. On mismatch, `Integrity verification: FAILED` is printed, `.part` is NOT promoted to the final file, and the corrupted partial file is removed.

---

## 13. Folder Structure

```text
StudyVault-pro/
├── Server.java
├── ClientHandler.java
├── Client.java
├── Server.class
├── ClientHandler.class
├── ClientHandler$FileSnapshot.class
├── Client.class
├── ServerFiles/
│   ├── CN_Notes.txt
│   ├── Java_Programs.txt
│   ├── QuestionBank.txt
│   └── Sample_CN_Lab.pdf
├── Downloads/
│   ├── CN_Notes.txt
│   ├── Java_Programs.txt
│   ├── QuestionBank.txt
│   └── Sample_CN_Lab.pdf
├── DownloadHistory.txt
├── DEVELOPMENT_REPORT.md
└── README.md
```

---

## 14. Compilation and Execution Commands

**Terminal 1 (Compile & Start Server):**
```cmd
cd /d "C:\Users\MANOJ KUMAR A\OneDrive\Desktop\StudyVault-pro"
javac Server.java ClientHandler.java Client.java
java Server
```

**Terminal 2+ (Run Client):**
```cmd
cd /d "C:\Users\MANOJ KUMAR A\OneDrive\Desktop\StudyVault-pro"
java Client
```

---

## 15. Testing Methodology and Actual Results (Executed on 2026-12-02)

### Test Classification
- **Automated Localhost Loopback Tests (Executed):** All 14 Stage 9 checks were executed directly against a live `java Server` on `127.0.0.1:5003` using real `java Client` JVM processes (`C:\Program Files\Java\jdk-26.0.1\bin\java.exe`).
- **Simulated Corruption Test (Executed):** A 100-byte `.part` file for `Java_Programs.txt` had byte `0` flipped locally (`'S'` -> `'Z'`) before resuming to test full-file SHA-256 mismatch handling.
- **Physical Multi-Computer LAN Test:** **Not executed** in this environment (single-machine localhost testing only; cross-device LAN execution requires opening TCP port `5003` on Windows Firewall and connecting via the server's LAN IP).

### Observed Final Test Results
1. **Compilation:** `javac Server.java ClientHandler.java Client.java` exited with code `0`.
2. **Empty History Check (Option 4 before downloads):** Displayed `No download history available.`
3. **File Listing & Search (`LIST` / `SEARCH`):** Listed all files in `ServerFiles/` (`5` during test including temporary 120 MB file) and `SEARCH "Notes"` returned `CN_Notes.txt`.
4. **Text File Download (`CN_Notes.txt`, `407` bytes):** `Expected` & `Actual SHA-256` matched (`d3c352fe11c3798d743b9a8cc068594d8fb8c5d1e44b737b5a072e49e2bd39fe`), `Integrity verification: PASSED`, saved & logged.
5. **Binary PDF Download (`Sample_CN_Lab.pdf`, `463` bytes):** `Expected` & `Actual SHA-256` matched (`ebc5cc8a510c33147e82b42a7257e6bb9ccc6534063a939422e49de3311dab8f`), `Integrity verification: PASSED`, saved & logged.
6. **Missing File (`MissingFile.txt`):** Server returned `FILE_NOT_FOUND`; not logged to history.
7. **Path Traversal (`../Client.java`):** Server blocked and returned `INVALID_REQUEST`; not logged to history.
8. **Corrupted Partial File (`Java_Programs.txt`):** Local 1-byte flip produced `Expected: 5f4063c1...` vs `Actual: 38efa44e...` → `Integrity verification: FAILED`, final file NOT saved, corrupted `.part` removed, and **not** recorded in `DownloadHistory.txt`.
9. **Interrupted & Resumed Download (`Large_Test_File.bin`, 120 MB = `125,829,120` bytes):** Attempt 1 interrupted at `11,116,544` bytes (not logged in history); Attempt 2 (new Client process) verified prior history persisted, resumed via `RESUME_OK` (`10.60 MB / 120.00 MB`), verified `20117bb498052703ffde9c0f99b247bf4ab8c846ae7c220fdc0ba281e09303c0`, printed `Integrity verification: PASSED`, and appended to `DownloadHistory.txt`.
10. **Simultaneous 3-Client Test:** 3 concurrent `java Client` processes ran concurrently (`QuestionBank.txt`, `Java_Programs.txt`, and `LIST` + `SEARCH "CN"`) and all exited with code `0`.
11. **History Persistence Across Restarts:** Fresh Client Session 3 (`Option 4`) displayed all 5 verified `SUCCESS` entries persisted in `DownloadHistory.txt`.

*(Temporary `Large_Test_File.bin` was removed after testing to keep the repository lightweight.)*

### Windows Downloads Destination Fix & Verification (Executed on 2026-12-02)
- **Fix Applied:** Updated `Client.java` to save all downloaded files and `.part` partial files directly inside the Windows user Downloads folder (`System.getProperty("user.home") + "\\Downloads"`, i.e. `C:\Users\MANOJ KUMAR A\Downloads`), resolved `DownloadHistory.txt` and `ServerFiles/` relative to the compiled `.class` application directory via `resolveApplicationBaseDir()`, and updated the post-transfer message to display `"Transfer received ... (verifying SHA-256...)"` before verification and `"Download completed and file saved successfully!"` only after final saving succeeds.
- **Test A (Real Windows Downloads Folder, launched from `C:\Users\MANOJ KUMAR A`):**
  - Confirmed `C:\Users\MANOJ KUMAR A\Downloads\CN_Notes.txt` did **not** exist before downloading (`False`).
  - Downloaded `CN_Notes.txt` through `java Client` → file automatically created at `C:\Users\MANOJ KUMAR A\Downloads\CN_Notes.txt` (`407` bytes), `SHA-256` matched (`d3c352fe11c3798d743b9a8cc068594d8fb8c5d1e44b737b5a072e49e2bd39fe`), contents matched `ServerFiles\CN_Notes.txt`, overwrite prompt (`n`) preserved the file, and `DownloadHistory.txt` logged `Status: SUCCESS` (`02-12-2026 23:13`).
- **Test B (Completely Empty Downloads Folder via `-Duser.home=<tempDir>`):**
  - Verified `<tempDir>\Downloads` did not exist beforehand (`False`).
  - Downloaded `QuestionBank.txt` (`299` bytes) → directory and file were automatically created at `<tempDir>\Downloads\QuestionBank.txt` with matching size (`299` bytes) and matching SHA-256 (`f59f5a95ad61fccb5115959e060b18dca411f153a6cb311be20c9325819ec931`).

---

## 16. Limitations and Future Enhancements

### Known Limitations
- Multi-client tests were verified on localhost (`127.0.0.1`); physical multi-PC Wi-Fi/LAN testing was not executed here.
- Fixed thread pool (`MAX_CONCURRENT_CLIENTS = 10`) queues connections beyond 10 simultaneous clients.
- `ServerFiles/` listing/search is flat (subdirectories are ignored).
- Server computes SHA-256 per `DOWNLOAD` request, adding one sequential read pass for very large files.

### Future Enhancements
- Caching file SHA-256 digests keyed by `(filename, size, mtime)` on the server to avoid re-hashing unchanged large files.
- Recursive subfolder browsing inside `ServerFiles/` with category filtering.
- Optional bandwidth throttling or transfer speed (`KB/s`) and ETA display in the progress line.

---

## 17. Conclusion

StudyVault Pro successfully meets every requirement across Stages 1–9 using pure Java TCP socket programming in Windows CMD. It demonstrates core Computer Networks concepts—connection-oriented TCP streams, custom application-layer framing, concurrent multithreaded servers, byte-offset resumable transfers, cryptographic SHA-256 verification, path-traversal defense, and persistent client logging—within a clean, beginner-friendly codebase.
