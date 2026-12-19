#!/usr/bin/env sh
# Source this helper; no credential value is written to stdout/stderr.
load_local_mysql_environment() {
  _local_mysql_root="$1"
  _local_mysql_file="${LOCAL_MYSQL_PASSWORD_FILE:-$_local_mysql_root/.secrets/local-mysql/password}"
  _local_mysql_url="${SPRING_DATASOURCE_URL:-${DB_URL:-jdbc:mysql://127.0.0.1:3306/traffic}}"
  _local_mysql_user="${SPRING_DATASOURCE_USERNAME:-${DB_USERNAME:-root}}"
  _local_mysql_password="${SPRING_DATASOURCE_PASSWORD:-${DB_PASSWORD:-}}"
  if [ -z "$_local_mysql_password" ] && [ -f "$_local_mysql_file" ] && [ "$_local_mysql_user" = root ]; then
    case "$_local_mysql_url" in
      jdbc:mysql://localhost/*|jdbc:mysql://localhost:3306/*|jdbc:mysql://127.0.0.1/*|jdbc:mysql://127.0.0.1:3306/*|jdbc:mysql://\[::1\]/*|jdbc:mysql://\[::1\]:3306/*)
        _local_mysql_password="$(cat "$_local_mysql_file")" || return 1
        [ -n "$_local_mysql_password" ] || { printf '%s\n' 'Local MySQL credential file is empty.' >&2; return 1; }
        ;;
    esac
  fi
  if [ -n "$_local_mysql_password" ]; then
    DB_PASSWORD="${DB_PASSWORD:-$_local_mysql_password}"
    SPRING_DATASOURCE_PASSWORD="${SPRING_DATASOURCE_PASSWORD:-$_local_mysql_password}"
    AUTH_DB_PASSWORD="${AUTH_DB_PASSWORD:-$_local_mysql_password}"
    RAG_DB_PASSWORD="${RAG_DB_PASSWORD:-$_local_mysql_password}"
    QUARKUS_DATASOURCE_PASSWORD="${QUARKUS_DATASOURCE_PASSWORD:-$_local_mysql_password}"
    export DB_PASSWORD SPRING_DATASOURCE_PASSWORD AUTH_DB_PASSWORD RAG_DB_PASSWORD QUARKUS_DATASOURCE_PASSWORD
  fi
  unset _local_mysql_root _local_mysql_file _local_mysql_url _local_mysql_user _local_mysql_password
}
