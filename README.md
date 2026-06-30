# store-with-wal

Dự án học tập: key-value store in-memory kết hợp **WAL (Write-Ahead Log)** và **Snapshot**.

Mục tiêu: hiểu cơ chế durability cơ bản (ghi log trước, recovery sau) trước khi đọc sâu hơn — đặc biệt [*Designing Data-Intensive Applications*](https://dataintensive.net/) (DDIA).

**Liên quan:** small-ledger (transaction/lock Postgres), replica-lag (primary/replica + sticky read).

---

## Tổng kết project

| Thành phần | Vai trò |
|------------|---------|
| `ConcurrentHashMap` | Nguồn dữ liệu phục vụ đọc/ghi realtime |
| `wal.log` | Sổ ghi append-only mọi thay đổi (INSERT/PUT/DELETE) |
| `snapshot.dat` | Ảnh chụp map tại một thời điểm — tránh replay WAL quá dài |
| `writeLock` | Đồng bộ ghi API, compact và recovery |
| CRC32 | Phát hiện record WAL bị ghi dở khi crash |

**Nguyên tắc cốt lõi:** mọi thao tác ghi đều append WAL trước, cập nhật map sau. Restart thì khôi phục từ snapshot + WAL.

---

## Stack

- Java 21
- Spring Boot 4.1
- Maven (kèm Maven Wrapper `./mvnw`)
- File local: `storage/wal.log`, `storage/snapshot.dat` (gitignored, tạo lúc runtime)

---

## Kiến trúc

```text
KeyValueStoreController          (REST API)
        |
KeyValueStoreService             (map + writeLock + business logic)
    |--- WalLogService            (append/read/truncate WAL)
    |--- SnapshotService          (save/load snapshot)
    |
WalStartupConfiguration          (recovery lúc boot)
WalCompactionScheduler             (compact định kỳ)
```

### Luồng ghi (INSERT / PUT / DELETE)

```text
lock write -> append WAL -> cập nhật map -> unlock write
```

`GET` chỉ đọc map, không ghi WAL, không cần lock.

### Luồng recovery (startup)

```text
lock write
  -> load snapshot.dat (nếu có)
  -> replay wal.log (verify CRC, dừng + cắt tail nếu lỗi)
  -> snapshot lại map
  -> truncate wal.log
unlock write
```

### Luồng compact (mỗi 5 giây)

```text
nếu wal.log >= 500 dòng:
  lock write -> snapshot map -> truncate wal.log -> unlock write
```

---

## Các phase đã hoàn thành

### Phase 1 — KV in-memory + REST API
- `ConcurrentHashMap<String, String>`
- CRUD qua HTTP, response `ApiResponse<T>`
- Chưa có persistence

### Phase 2 — WAL append-only
- Mọi write ghi vào `wal.log` theo format `OP|key|value`
- Startup replay WAL vào map theo thứ tự

### Phase 3 — CRC32 + tail recovery
- Mỗi dòng WAL kèm CRC32
- Replay verify CRC; gặp lỗi thì dừng và truncate tail hỏng

### Phase 4 — Snapshot + compact
- Snapshot map định kỳ khi WAL đủ dài
- Recovery: snapshot + WAL delta -> snapshot lại -> truncate WAL
- Ghi snapshot atomic (`tmp` + rename)

---

## Định dạng WAL

Append-only, mỗi dòng kết thúc bằng newline:

```text
INSERT|key|value|crc32
PUT|key|value|crc32
DELETE|key||crc32
```

CRC32:
- INSERT/PUT: `crc32(operation + key + value)`
- DELETE: `crc32("DELETE" + key)`

## Định dạng Snapshot

```json
{"version":1,"entries":{"k1":"v1","k2":"v2"}}
```

Ghi atomic: `snapshot.dat.tmp` → rename `snapshot.dat`

---

## API

| Method | Endpoint | Mô tả |
|--------|----------|-------|
| POST | `/api/kv/{key}` | Tạo mới — body: `{"value":"..."}` |
| PUT | `/api/kv/{key}` | Cập nhật value (key phải tồn tại) |
| GET | `/api/kv/{key}` | Đọc theo key |
| DELETE | `/api/kv/{key}` | Xóa key |

### Response format

Mọi endpoint trả `ApiResponse<T>`:

```json
{
  "code": "S200",
  "desc": "Success",
  "data": { "key": "user1", "value": "alice" }
}
```

### Mã lỗi

| Code | HTTP | Ý nghĩa |
|------|------|---------|
| `S200` | 200 | Thành công |
| `KV400` | 400 | Key/value không hợp lệ (rỗng, chứa `\|` hoặc newline) |
| `KV404` | 400 | Key không tồn tại |
| `KV409` | 400 | Key đã tồn tại (POST) |
| `KV500` | 500 | Lỗi hệ thống |

---

## Cấu hình

```properties
app.wal.file-path=storage/wal.log
app.snapshot.file-path=storage/snapshot.dat
app.wal.compact.line-threshold=500
app.wal.compact.check-interval-ms=5000
```

---

## Chạy project

**Yêu cầu:** JDK 21+

```bash
./mvnw test
./mvnw spring-boot:run
```

Server mặc định: `http://localhost:8080`

Ví dụ API:

```bash
curl -X POST "http://localhost:8080/api/kv/user1" \
  -H "Content-Type: application/json" \
  -d '{"value":"alice"}'

curl "http://localhost:8080/api/kv/user1"

curl -X PUT "http://localhost:8080/api/kv/user1" \
  -H "Content-Type: application/json" \
  -d '{"value":"bob"}'

curl -X DELETE "http://localhost:8080/api/kv/user1"
```

### Thí nghiệm recovery

```bash
# 1. Tạo vài key, dừng app (Ctrl+C)
# 2. Xem storage/wal.log và storage/snapshot.dat
# 3. Khởi động lại — state được khôi phục, WAL truncate sau recovery
./mvnw spring-boot:run
```

Sau recovery startup, WAL được snapshot lại và truncate về rỗng (xem luồng recovery ở trên).

---

## Cấu trúc package

```text
application/
  controller/     KeyValueStoreController
  dto/            ApiResponse, KeyValueUpsertRequest, KeyValueResponse
  error/          GlobalExceptionHandler
domain/
  service/        KeyValueStoreService (lõi)
  exception/      BusinessException
infras/
  config/         WalLogService, SnapshotService, scheduler, startup
  constant/       ErrorCode
storage/          wal.log, snapshot.dat (runtime, gitignored)
```

---

## Class quan trọng

| Class | File | Trách nhiệm |
|-------|------|-------------|
| `KeyValueStoreService` | `domain/service/` | Map, lock, CRUD, recovery, compact |
| `WalLogService` | `infras/config/` | Append/read/truncate WAL |
| `SnapshotService` | `infras/config/` | Save/load snapshot JSON |
| `WalCrc32` | `infras/config/` | Checksum record WAL |
| `WalCompactionScheduler` | `infras/config/` | Thread compact 5s/lần |
| `WalStartupConfiguration` | `infras/config/` | Recovery lúc boot |

---

## Giới hạn đã biết (cố ý chưa làm)

Đây là lab học tập, **không** phải database production:

| Giới hạn | Giải thích |
|----------|------------|
| Không `fsync` | Append file qua OS cache; mất điện có thể mất record mới nhất |
| `kill -9` | JVM không kịp flush — không recovery được |
| Crash giữa các bước I/O | Snapshot + truncate không atomic hoàn toàn |
| Single-node | Không replication, không consensus |
| Không transaction/MVCC | Chỉ put/get/delete đơn giản |

Những phần này sẽ được DDIA giải thích sâu hơn (chương 3, 5, 7).

---

## Map sang DDIA (gợi ý đọc)

| Project này | DDIA |
|-------------|------|
| WAL append-only | Ch. 3 — Log-structured storage |
| Snapshot + compact | Ch. 3 — SSTable, compaction |
| CRC32 | Ch. 3 — Detecting corruption |
| (chưa có) fsync | Ch. 3 — Durability tradeoffs |
| (chưa có) replication | Ch. 5 — Replication |
| (chưa có) transactions | Ch. 7 — Transactions |

---

## Test

```bash
./mvnw test
```

Unit test chính: `KeyValueStoreServiceWalTest`

| Test case | Kiểm tra |
|-----------|----------|
| WAL + CRC + recovery | Ghi 4 op, restart, state đúng, WAL rỗng sau recovery |
| CRC lỗi + truncate tail | Corrupt dòng giữa file, chỉ giữ phần hợp lệ |
| Compact ngưỡng | WAL >= threshold → snapshot + truncate |
| Snapshot + WAL delta | Snapshot cũ + WAL mới → merge đúng |

---

## Bước tiếp theo (tùy chọn, sau khi đọc DDIA)

- `fsync` policy sau mỗi WAL append
- WAL segmentation (`wal-0001.log`, rotate)
- Replication (primary ghi WAL, replica replay)
- Metric: recovery time, WAL size, compact count
