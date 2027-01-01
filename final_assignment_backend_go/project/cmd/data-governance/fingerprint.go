package main

import (
	"context"
	"database/sql"
	"errors"
	"fmt"
	"sort"
	"strings"
)

type DataFingerprint struct {
	Count  int64  `json:"count"`
	SHA256 string `json:"sha256"`
}
type TableFingerprint struct {
	Name   string          `json:"name"`
	Data   DataFingerprint `json:"data"`
	Schema DataFingerprint `json:"schema"`
	DDL    DataFingerprint `json:"ddl"`
}
type FullFingerprint struct {
	Target            Target                       `json:"target"`
	CreatedAt         string                       `json:"createdAt"`
	ServerVersion     string                       `json:"serverVersion"`
	SessionTimeZone   string                       `json:"sessionTimeZone"`
	SystemTimeZoneRaw []byte                       `json:"systemTimeZoneRaw"`
	Tables            []TableFingerprint           `json:"tables"`
	Objects           map[string]DataFingerprint   `json:"objects"`
	Definitions       map[string]map[string][]byte `json:"definitions"`
}

func readDDL(ctx context.Context, tx *sql.Tx, kind, name string) (DataFingerprint, map[string][]byte, error) {
	var fp DataFingerprint
	rows, err := tx.QueryContext(ctx, "SHOW CREATE "+kind+" "+identifier(name))
	if err != nil {
		return fp, nil, err
	}
	defer rows.Close()
	columns, err := rows.Columns()
	if err != nil {
		return fp, nil, err
	}
	if !rows.Next() {
		return fp, nil, errors.New("DDL definition was not available")
	}
	values := make([]sql.NullString, len(columns))
	pointers := make([]any, len(values))
	for index := range values {
		pointers[index] = &values[index]
	}
	if err := rows.Scan(pointers...); err != nil {
		return fp, nil, err
	}
	cells := map[string][]byte{}
	for index, column := range columns {
		if values[index].Valid {
			cells[column] = []byte(values[index].String)
		} else {
			cells[column] = nil
		}
	}
	bodyField := map[string]string{"TABLE": "Create Table", "VIEW": "Create View", "PROCEDURE": "Create Procedure", "FUNCTION": "Create Function", "TRIGGER": "SQL Original Statement"}[kind]
	if len(cells[bodyField]) == 0 {
		return fp, nil, errors.New("full DDL text was not readable for the selected object")
	}
	if rows.Next() {
		return fp, nil, errors.New("DDL query returned multiple definitions")
	}
	if err := rows.Err(); err != nil {
		return fp, nil, err
	}
	fp.Count = 1
	fp.SHA256 = digest(cells)
	return fp, cells, nil
}

// Complete logical data hashes include every column and duplicate row, without
// relying on a particular primary key shape or truncating GROUP_CONCAT output.
func fingerprintRows(columns, hashes []string) string {
	ordered := append([]string{}, hashes...)
	sort.Strings(ordered)
	return digest(struct{ Columns, Rows []string }{columns, ordered})
}

func queryFingerprint(ctx context.Context, tx *sql.Tx, query string, maxRows int, args ...any) (DataFingerprint, error) {
	var result DataFingerprint
	rows, err := tx.QueryContext(ctx, query, args...)
	if err != nil {
		return result, err
	}
	defer rows.Close()
	columns, err := rows.Columns()
	if err != nil {
		return result, err
	}
	hashes := []string{}
	for rows.Next() {
		if result.Count >= int64(maxRows) {
			return result, errors.New("full fingerprint exceeds explicit row limit; no truncated result is accepted")
		}
		values := make([]sql.NullString, len(columns))
		pointers := make([]any, len(columns))
		for index := range values {
			pointers[index] = &values[index]
		}
		if err := rows.Scan(pointers...); err != nil {
			return result, err
		}
		cells := map[string][]byte{}
		for index, column := range columns {
			if values[index].Valid {
				cells[column] = []byte(values[index].String)
			} else {
				cells[column] = nil
			}
		}
		hashes = append(hashes, digest(cells))
		result.Count++
	}
	if err := rows.Err(); err != nil {
		return result, err
	}
	result.SHA256 = fingerprintRows(columns, hashes)
	return result, nil
}

func fingerprint(ctx context.Context, target Target, dsn string, maxRows int) (FullFingerprint, error) {
	var result FullFingerprint
	if maxRows <= 0 {
		return result, errors.New("max-rows must be positive")
	}
	cfg, err := connectionConfig(target, dsn)
	if err != nil {
		return result, err
	}
	db, err := sql.Open("mysql", cfg.FormatDSN())
	if err != nil {
		return result, err
	}
	defer db.Close()
	db.SetMaxOpenConns(1)
	tx, err := db.BeginTx(ctx, &sql.TxOptions{Isolation: sql.LevelRepeatableRead, ReadOnly: true})
	if err != nil {
		return result, err
	}
	defer tx.Rollback()
	identity, err := readInstance(ctx, tx, target)
	if err != nil {
		return result, err
	}
	result = FullFingerprint{Target: identity.Target, CreatedAt: identity.CreatedAt, ServerVersion: identity.ServerVersion, SessionTimeZone: identity.SessionTimeZone, SystemTimeZoneRaw: identity.SystemTimeZoneRaw, Tables: []TableFingerprint{}, Objects: map[string]DataFingerprint{}, Definitions: map[string]map[string][]byte{}}
	rows, err := tx.QueryContext(ctx, "SELECT TABLE_NAME,ENGINE FROM information_schema.tables WHERE TABLE_SCHEMA=? AND TABLE_TYPE='BASE TABLE' ORDER BY TABLE_NAME", target.Database)
	if err != nil {
		return result, err
	}
	var tables []string
	for rows.Next() {
		var name, engine string
		if err := rows.Scan(&name, &engine); err != nil {
			rows.Close()
			return result, err
		}
		if !strings.EqualFold(engine, "InnoDB") {
			rows.Close()
			return result, fmt.Errorf("cannot fingerprint a consistent non-InnoDB table %s", name)
		}
		tables = append(tables, name)
	}
	if err := rows.Err(); err != nil {
		rows.Close()
		return result, err
	}
	if err := rows.Close(); err != nil {
		return result, err
	}
	for _, name := range tables {
		data, err := queryFingerprint(ctx, tx, "SELECT * FROM "+identifier(name), maxRows)
		if err != nil {
			return result, fmt.Errorf("fingerprint data %s: %w", name, err)
		}
		schema, err := queryFingerprint(ctx, tx, "SELECT COLUMN_NAME,ORDINAL_POSITION,DATA_TYPE,COLUMN_TYPE,IS_NULLABLE,COLUMN_DEFAULT,COLUMN_KEY,EXTRA,CHARACTER_SET_NAME,COLLATION_NAME FROM information_schema.columns WHERE TABLE_SCHEMA=? AND TABLE_NAME=? ORDER BY ORDINAL_POSITION", maxRows, target.Database, name)
		if err != nil {
			return result, err
		}
		ddl, definition, err := readDDL(ctx, tx, "TABLE", name)
		if err != nil {
			return result, err
		}
		result.Definitions["TABLE#"+name] = definition
		result.Tables = append(result.Tables, TableFingerprint{Name: name, Data: data, Schema: schema, DDL: ddl})
	}
	queries := map[string]string{
		"views":       "SELECT TABLE_NAME,VIEW_DEFINITION,CHECK_OPTION,IS_UPDATABLE,SECURITY_TYPE FROM information_schema.views WHERE TABLE_SCHEMA=?",
		"routines":    "SELECT ROUTINE_NAME,ROUTINE_TYPE,DTD_IDENTIFIER,ROUTINE_DEFINITION,IS_DETERMINISTIC,SQL_DATA_ACCESS,SECURITY_TYPE,SQL_MODE FROM information_schema.routines WHERE ROUTINE_SCHEMA=?",
		"triggers":    "SELECT TRIGGER_NAME,EVENT_MANIPULATION,EVENT_OBJECT_TABLE,ACTION_TIMING,ACTION_STATEMENT,SQL_MODE FROM information_schema.triggers WHERE TRIGGER_SCHEMA=?",
		"foreignKeys": "SELECT CONSTRAINT_NAME,TABLE_NAME,COLUMN_NAME,ORDINAL_POSITION,REFERENCED_TABLE_NAME,REFERENCED_COLUMN_NAME FROM information_schema.key_column_usage WHERE TABLE_SCHEMA=? AND REFERENCED_TABLE_NAME IS NOT NULL",
	}
	for kind, query := range queries {
		value, err := queryFingerprint(ctx, tx, query, maxRows, target.Database)
		if err != nil {
			return result, err
		}
		result.Objects[kind] = value
	}
	definitionQueries := map[string]string{
		"VIEW":    "SELECT TABLE_NAME FROM information_schema.views WHERE TABLE_SCHEMA=? ORDER BY TABLE_NAME",
		"ROUTINE": "SELECT ROUTINE_NAME,ROUTINE_TYPE FROM information_schema.routines WHERE ROUTINE_SCHEMA=? ORDER BY ROUTINE_NAME",
		"TRIGGER": "SELECT TRIGGER_NAME FROM information_schema.triggers WHERE TRIGGER_SCHEMA=? ORDER BY TRIGGER_NAME",
	}
	for group, query := range definitionQueries {
		items, err := tx.QueryContext(ctx, query, target.Database)
		if err != nil {
			return result, err
		}
		var names [][2]string
		for items.Next() {
			var name, kind string
			kind = group
			if group == "ROUTINE" {
				err = items.Scan(&name, &kind)
			} else {
				err = items.Scan(&name)
			}
			if err != nil {
				items.Close()
				return result, err
			}
			if kind != "VIEW" && kind != "TRIGGER" && kind != "PROCEDURE" && kind != "FUNCTION" {
				items.Close()
				return result, errors.New("unexpected DDL object kind")
			}
			names = append(names, [2]string{kind, name})
		}
		if err := items.Err(); err != nil {
			items.Close()
			return result, err
		}
		if err := items.Close(); err != nil {
			return result, err
		}
		for _, item := range names {
			_, definition, err := readDDL(ctx, tx, item[0], item[1])
			if err != nil {
				return result, err
			}
			result.Definitions[item[0]+"#"+item[1]] = definition
		}
	}
	if err := tx.Commit(); err != nil {
		return result, err
	}
	return result, nil
}
