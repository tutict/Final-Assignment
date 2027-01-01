# Database Migrations

This directory contains database migration scripts for the Traffic Management System.

## Migration Tool

We use [golang-migrate](https://github.com/golang-migrate/migrate) for database migrations.

### Installation

```bash
# Windows (Scoop)
scoop install migrate

# Mac (Homebrew)
brew install golang-migrate

# Or download binary
# https://github.com/golang-migrate/migrate/releases
```

### Usage

#### Apply Migrations (Up)

```bash
# Apply all pending migrations
migrate -path database/migrations -database "mysql://user:password@tcp(localhost:3306)/traffic_db" up

# Apply specific number of migrations
migrate -path database/migrations -database "mysql://user:password@tcp(localhost:3306)/traffic_db" up 1
```

#### Rollback Migrations (Down)

```bash
# Rollback last migration
migrate -path database/migrations -database "mysql://user:password@tcp(localhost:3306)/traffic_db" down 1

# Rollback all migrations
migrate -path database/migrations -database "mysql://user:password@tcp(localhost:3306)/traffic_db" down
```

#### Check Migration Status

```bash
migrate -path database/migrations -database "mysql://user:password@tcp(localhost:3306)/traffic_db" version
```

#### Force Version (if migration fails)

```bash
# Force set version (use with caution!)
migrate -path database/migrations -database "mysql://user:password@tcp(localhost:3306)/traffic_db" force <version>
```

## Migrations

### 000001: Account Driver Link

**Purpose**: Connect driver_information with sys_user authentication system

**Changes**:
- Add `auth_user_id` to `driver_information` table
- Add `driver_id` to business tables (vehicle, fine, payment, appeal)
- Create foreign key constraints
- Create performance indexes

**Files**:
- `000001_account_driver_link.up.sql`
- `000001_account_driver_link.down.sql`

### 000002: Payment Version

**Purpose**: Add optimistic locking to payment records

**Changes**:
- Add `version` column to `payment_record`
- Create index for version queries

**Usage**:
```go
// Update with version check
UPDATE payment_record 
SET amount = ?, status = ?, version = version + 1 
WHERE payment_id = ? AND version = ?
```

**Files**:
- `000002_payment_version.up.sql`
- `000002_payment_version.down.sql`

### 000003: Request History Defaults

**Purpose**: Add default values to sys_request_history for better data quality

**Changes**:
- Set default values for `request_method`, `request_url`, `business_type`
- Update existing NULL values

**Files**:
- `000003_request_history_defaults.up.sql`
- `000003_request_history_defaults.down.sql`

### 000006: Appeal Reason Capacity

The published workflow accepts up to 500 characters; the original traffic.sql column holds 255. Apply `000006_appeal_reason_capacity.up.sql` before enabling those requests on an existing database. It preserves historical reason values and declares the column nullable with a new comment. Before applying it, verify the standard `traffic.sql` definition: a nullable VARCHAR column with DEFAULT NULL, using the table's character set and collation. `MODIFY COLUMN` does not preserve custom attributes omitted from its declaration; a database with a custom column collation or default needs a separately reviewed migration.

The down migration uses strict SQL mode and refuses to shrink while any reason exceeds 255 characters, including soft-deleted records. Stop writers that can create long reasons before an intended rollback; the strict ALTER remains the final guard. Do not truncate/delete records or force version 5 to pretend the rollback succeeded. The tests verify full UTF-8 readback, refusal with retained values, and successful rollback of NULL, empty and 255-character reasons on disposable databases.

With golang-migrate, the refused DOWN normally leaves version `5 (dirty)`, even though the physical column is still VARCHAR(500). The runner sets the target version dirty before executing the script. Inspect the actual schema and data before any recovery:

```sql
SHOW CREATE TABLE appeal_record;
SELECT CHARACTER_MAXIMUM_LENGTH, IS_NULLABLE, COLUMN_DEFAULT,
       CHARACTER_SET_NAME, COLLATION_NAME
FROM information_schema.columns
WHERE table_schema = DATABASE() AND table_name = 'appeal_record'
  AND column_name = 'rejection_reason';
SELECT appeal_id, CHAR_LENGTH(rejection_reason)
FROM appeal_record WHERE CHAR_LENGTH(rejection_reason) > 255;
```

Only after confirming that the failed ALTER preserved the version-6 schema and complete data, an operator may use `migrate ... force 6` to clear the dirty marker and remain on version 6. This does not change the column or reconcile long reasons. Investigate any other failure before choosing a version. A later rollback requires separately reviewed data reconciliation and another successful DOWN, resulting in clean version 5.

The MySQL driver executes the script on one connection with multiple statements enabled. When ALTER fails, the final SQL-mode restoration statement is not executed. The CLI closes its connection when it exits. An embedded runner must restore/discard that session before returning it to a pool; it must not assume the failed script restored the old mode. `TestPublished500CharacterReasonFitsDatabase` covers the SQL guard; the local CLI facts additionally verify the real tool's version lifecycle.

## Best Practices

### Before Running Migrations

1. **Backup Database**
   ```bash
   mysqldump -u user -p traffic_db > backup_$(date +%Y%m%d_%H%M%S).sql
   ```

2. **Test on Staging**
   - Always test migrations on staging environment first
   - Verify data integrity after migration

3. **Check Current Version**
   ```bash
   migrate -path database/migrations -database "..." version
   ```

### Migration Guidelines

1. **Naming Convention**: `<version>_<description>.up.sql` and `<version>_<description>.down.sql`
2. **Idempotency**: Use `IF NOT EXISTS` / `IF EXISTS` where possible
3. **Backwards Compatibility**: Ensure applications can work during migration
4. **Small Steps**: Break large migrations into smaller, reversible steps
5. **Data Migration**: Separate schema changes from data changes when possible

### Creating New Migrations

```bash
# Create new migration files
migrate create -ext sql -dir database/migrations -seq <migration_name>
```

Example:
```bash
migrate create -ext sql -dir database/migrations -seq add_user_status
# Creates:
# - 000004_add_user_status.up.sql
# - 000004_add_user_status.down.sql
```

## Production Deployment

### Step 1: Backup

```bash
# Full backup
mysqldump -u user -p --single-transaction --routines --triggers traffic_db > backup.sql

# Verify backup
mysql -u user -p test_db < backup.sql
```

### Step 2: Apply Migrations

```bash
# Inspect the current version and dirty marker (this is not a dry run)
migrate -path database/migrations -database "..." version

# Apply migrations
migrate -path database/migrations -database "..." up

# Verify
migrate -path database/migrations -database "..." version
```

### Step 3: Verify Data

```sql
-- Check driver-auth links
SELECT COUNT(*) FROM driver_information WHERE auth_user_id IS NOT NULL;

-- Check payment versions
SELECT COUNT(*) FROM payment_record WHERE version >= 0;

-- Check request history defaults
SELECT COUNT(*) FROM sys_request_history WHERE request_method = 'UNKNOWN';
```

### Rollback Plan

If migration fails:

```bash
# Rollback last migration
migrate -path database/migrations -database "..." down 1

# Restore from backup (if needed)
mysql -u user -p traffic_db < backup.sql
```

## Troubleshooting

### Migration Stuck

```bash
# Check dirty state
migrate -path database/migrations -database "..." version

# If dirty, force version (after manual fix)
migrate -path database/migrations -database "..." force <version>
```

### Foreign Key Errors

- Check that referenced tables/columns exist
- Verify data integrity before adding constraints
- Use `ON DELETE SET NULL` for optional relationships

### Performance Issues

- Run migrations during low-traffic periods
- Monitor query execution time
- Consider using `ALGORITHM=INPLACE` for large tables (MySQL 5.6+)

## CI/CD Integration

### Automated Migrations

```yaml
# .github/workflows/deploy.yml
- name: Run Database Migrations
  run: |
    migrate -path database/migrations \
            -database "${{ secrets.DATABASE_URL }}" \
            up
```

### Validation

```bash
# Inspect migration state; golang-migrate has no validate or dry-run command
migrate -path database/migrations -database "..." version

# Test migrations on CI
migrate -path database/migrations -database "test_db_url" up
migrate -path database/migrations -database "test_db_url" down
```

---

**⚠️ Important**: Always backup your database before running migrations in production!

## 未部署项目的本地 000006 等价修正（2027-01-01）

用户授权仅修改本地环境。已对 `127.0.0.1:3306/traffic` 的已验证实例执行等价UP，`appeal_record.rejection_reason` 为 `VARCHAR(500)`。标准UP会替换原中文comment；本次从完整备份提取原列定义，只改255→500，保留NULL/default、原utf8mb4/utf8mb4_unicode_ci及中文注释。MySQL扩列后仅对该列显式显示原字符集，实际属性不变。

完整备份独立恢复、26基础表全列数据哈希和38对象完整DDL比较通过。500汉字/1500字节的严格DOWN拒绝且保留原文，来自隔离副本；未在原库写入测试行。原生客户端最终使用固定参数、UTF8标准输入，早期SOURCE/参数包装失败均保留日志。未伪造迁移版本或运行force，不应再次向本地库重复执行UP。

恢复材料在当前用户私密目录 `artifacts/data-governance-20270101/local-traffic-20270101/`，包括 `traffic-before.sql`、`rollback-to-original.sql`、`local-up.sql` 和完整前后指纹。精确rollback仍受严格长度限制，不得为回退截断数据。报告见 `artifacts/data-governance-20270101/LOCAL-REPORT.md`；历史来源待核验项没有被改写。
