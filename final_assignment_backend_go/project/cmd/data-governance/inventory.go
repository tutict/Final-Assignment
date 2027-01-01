package main

import (
	"context"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"net"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	mysql "github.com/go-sql-driver/mysql"
)

func connectionConfig(target Target, dsn string) (*mysql.Config, error) {
	if target.Host == "" || target.Port == "" || target.Database == "" {
		return nil, errors.New("explicit --host, --port and --database are required; no application defaults are used")
	}
	port, err := strconv.Atoi(target.Port)
	if err != nil || port < 1 || port > 65535 || strconv.Itoa(port) != target.Port {
		return nil, errors.New("invalid explicit connection port")
	}
	if dsn == "" {
		return nil, errors.New("the specified private DSN environment variable is empty")
	}
	cfg, err := mysql.ParseDSN(dsn)
	if err != nil {
		return nil, errors.New("private MySQL DSN could not be parsed; its value was not logged")
	}
	host, dsnPort, err := net.SplitHostPort(cfg.Addr)
	if err != nil || cfg.Net != "tcp" || !strings.EqualFold(host, target.Host) || dsnPort != target.Port || cfg.DBName != target.Database {
		return nil, errors.New("DSN does not match the explicitly selected TCP host, port and database")
	}
	loopback := strings.EqualFold(host, "localhost")
	if ip := net.ParseIP(host); ip != nil {
		loopback = ip.IsLoopback()
	}
	if !loopback && (cfg.TLSConfig == "" || cfg.TLSConfig == "false" || cfg.TLSConfig == "skip-verify" || cfg.TLSConfig == "preferred") {
		return nil, errors.New("remote inventory requires verified TLS; supply the existing secure connection configuration or an explicit local tunnel endpoint")
	}
	cfg.MultiStatements = false
	cfg.AllowAllFiles = false
	cfg.InterpolateParams = false
	cfg.ParseTime = false
	cfg.Timeout = 10 * time.Second
	cfg.ReadTimeout = 30 * time.Second
	cfg.WriteTimeout = 30 * time.Second
	// The snapshot explicitly observes technical TIMESTAMP values in UTC; business
	// DATETIME remains the server's original wall-clock string.
	cfg.Params = map[string]string{"charset": "utf8mb4", "time_zone": "'+00:00'"}
	return cfg, nil
}

func inventory(ctx context.Context, target Target, dsn string, maxRows int) (Snapshot, error) {
	var snapshot Snapshot
	if maxRows <= 0 {
		return snapshot, errors.New("max-rows must be positive")
	}
	cfg, err := connectionConfig(target, dsn)
	if err != nil {
		return snapshot, err
	}
	db, err := sql.Open("mysql", cfg.FormatDSN())
	if err != nil {
		return snapshot, errors.New("MySQL connection configuration failed")
	}
	defer db.Close()
	db.SetMaxOpenConns(1)
	tx, err := db.BeginTx(ctx, &sql.TxOptions{Isolation: sql.LevelRepeatableRead, ReadOnly: true})
	if err != nil {
		return snapshot, fmt.Errorf("begin read-only snapshot: %w", err)
	}
	defer tx.Rollback()
	snapshot, err = readInstance(ctx, tx, target)
	if err != nil {
		return snapshot, err
	}
	target = snapshot.Target
	names := make([]string, 0, len(selectedColumns))
	for name := range selectedColumns {
		names = append(names, name)
	}
	sort.Strings(names)
	for _, name := range names {
		var engine string
		err := tx.QueryRowContext(ctx, "SELECT ENGINE FROM information_schema.tables WHERE table_schema=? AND table_name=?", target.Database, name).Scan(&engine)
		if errors.Is(err, sql.ErrNoRows) {
			snapshot.MissingTables = append(snapshot.MissingTables, name)
			continue
		}
		if err != nil {
			return snapshot, fmt.Errorf("read table engine %s: %w", name, err)
		}
		if !strings.EqualFold(engine, "InnoDB") {
			return snapshot, fmt.Errorf("table %s is not InnoDB; a consistent read-only snapshot cannot be claimed", name)
		}
		columns, err := readColumns(ctx, tx, target.Database, name)
		if err != nil {
			return snapshot, err
		}
		snapshot.Columns = append(snapshot.Columns, columns...)
		table, err := readTable(ctx, tx, name, columns, maxRows)
		if err != nil {
			return snapshot, err
		}
		snapshot.Tables = append(snapshot.Tables, table)
	}
	if err := tx.Commit(); err != nil {
		return snapshot, fmt.Errorf("finish read-only snapshot: %w", err)
	}
	snapshot.SHA256 = snapshotDigest(snapshot)
	return snapshot, validateSnapshot(snapshot)
}

func readInstance(ctx context.Context, tx *sql.Tx, target Target) (Snapshot, error) {
	var snapshot Snapshot
	var actualDatabase, uuid string
	var systemTimeZoneHex string
	if err := tx.QueryRowContext(ctx, "SELECT DATABASE(), @@server_uuid, @@version, @@session.time_zone, HEX(@@system_time_zone), @@session.sql_mode").Scan(&actualDatabase, &uuid, &snapshot.ServerVersion, &snapshot.SessionTimeZone, &systemTimeZoneHex, &snapshot.SQLMode); err != nil {
		return snapshot, fmt.Errorf("read specified server identity: %w", err)
	}
	systemTimeZoneRaw, err := hex.DecodeString(systemTimeZoneHex)
	if err != nil {
		return snapshot, errors.New("server timezone raw bytes could not be decoded")
	}
	snapshot.SystemTimeZoneRaw = systemTimeZoneRaw
	if utf8.Valid(systemTimeZoneRaw) {
		snapshot.SystemTimeZone = string(systemTimeZoneRaw)
	} else {
		snapshot.SystemTimeZone = "HEX:" + systemTimeZoneHex
	}
	if actualDatabase != target.Database || uuid == "" || target.ServerUUID != "" && target.ServerUUID != uuid {
		return snapshot, errors.New("connected instance or database does not match the selected target")
	}
	target.ServerUUID = uuid
	snapshot.Target = target
	snapshot.Format = 1
	snapshot.CreatedAt = time.Now().UTC().Format(time.RFC3339Nano)
	return snapshot, nil
}

func readColumns(ctx context.Context, tx *sql.Tx, database, table string) ([]Column, error) {
	rows, err := tx.QueryContext(ctx, "SELECT column_name,data_type,column_type,is_nullable,column_key FROM information_schema.columns WHERE table_schema=? AND table_name=? ORDER BY ordinal_position", database, table)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var columns []Column
	for rows.Next() {
		column := Column{Table: table}
		if err := rows.Scan(&column.Name, &column.DataType, &column.ColumnType, &column.Nullable, &column.Key); err != nil {
			return nil, err
		}
		columns = append(columns, column)
	}
	return columns, rows.Err()
}

func identifier(value string) string { return "`" + strings.ReplaceAll(value, "`", "``") + "`" }

func readTable(ctx context.Context, tx *sql.Tx, name string, columns []Column, maxRows int) (Table, error) {
	table := Table{Name: name, Rows: []Row{}}
	var selected []string
	for _, column := range columns {
		if column.Key == "PRI" {
			if table.PrimaryKey != "" {
				return table, fmt.Errorf("table %s has a composite primary key; explicit support is required", name)
			}
			table.PrimaryKey = column.Name
		}
		if contains(selectedColumns[name], column.Name) || column.Key == "PRI" {
			selected = append(selected, column.Name)
		}
	}
	if table.PrimaryKey == "" {
		return table, fmt.Errorf("table %s has no primary key", name)
	}
	if err := tx.QueryRowContext(ctx, "SELECT COUNT(*) FROM "+identifier(name)).Scan(&table.Count); err != nil {
		return table, err
	}
	if table.Count > int64(maxRows) {
		return table, fmt.Errorf("table %s contains %d rows, exceeds explicit max-rows=%d; no truncated snapshot was created", name, table.Count, maxRows)
	}
	quoted := make([]string, len(selected))
	for index, column := range selected {
		quoted[index] = identifier(column)
	}
	rows, err := tx.QueryContext(ctx, "SELECT "+strings.Join(quoted, ",")+" FROM "+identifier(name)+" ORDER BY "+identifier(table.PrimaryKey))
	if err != nil {
		return table, err
	}
	defer rows.Close()
	for rows.Next() {
		values := make([]sql.NullString, len(selected))
		pointers := make([]any, len(values))
		for index := range values {
			pointers[index] = &values[index]
		}
		if err := rows.Scan(pointers...); err != nil {
			return table, err
		}
		row := Row{Cells: map[string][]byte{}}
		for index, column := range selected {
			if values[index].Valid {
				row.Cells[column] = []byte(values[index].String)
			} else {
				row.Cells[column] = nil
			}
		}
		row.ID = string(row.Cells[table.PrimaryKey])
		row.SHA256 = rowDigest(row)
		table.Rows = append(table.Rows, row)
	}
	if err := rows.Err(); err != nil {
		return table, err
	}
	if int64(len(table.Rows)) != table.Count {
		return table, fmt.Errorf("table %s snapshot count is inconsistent", name)
	}
	return table, nil
}
