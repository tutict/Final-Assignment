// Command data-governance inventories a specified MySQL instance without running
// application initialization. It has no database or index mutation command.
package main

import (
	"context"
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"io"
	"os"
	"os/exec"
	"os/user"
	"path/filepath"
	"runtime"
	"strings"
	"time"
)

func main() {
	if err := run(os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}

func run(args []string) error {
	if len(args) == 0 {
		return errors.New("use inventory, draft, or validate; no write/DDL/index command is provided")
	}
	flags := flag.NewFlagSet(args[0], flag.ContinueOnError)
	snapshotPath := flags.String("snapshot", "", "inventory JSON path")
	planPath := flags.String("plan", "", "offline plan JSON path")
	output := flags.String("out", "", "new private output directory (inventory) or new output JSON (draft)")
	host := flags.String("host", "", "explicit connection host")
	port := flags.String("port", "", "explicit connection port")
	database := flags.String("database", "", "explicit database name")
	serverUUID := flags.String("server-uuid", "", "expected server UUID, when already known")
	dsnEnv := flags.String("dsn-env", "DATA_GOVERNANCE_DSN", "environment variable containing the private MySQL DSN")
	maxRows := flags.Int("max-rows", 100000, "maximum complete rows per selected table; exceeding it fails, never truncates")
	if err := flags.Parse(args[1:]); err != nil {
		if errors.Is(err, flag.ErrHelp) {
			return nil
		}
		return err
	}
	if flags.NArg() != 0 {
		return errors.New("unexpected positional arguments")
	}
	switch args[0] {
	case "fingerprint":
		if *output == "" {
			return errors.New("fingerprint requires a new --out JSON file")
		}
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
		defer cancel()
		result, err := fingerprint(ctx, Target{Host: *host, Port: *port, Database: *database, ServerUUID: *serverUUID}, os.Getenv(*dsnEnv), *maxRows)
		if err != nil {
			return err
		}
		return writeJSONNew(*output, result)
	case "inventory":
		if *output == "" {
			return errors.New("inventory requires a new --out directory")
		}
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
		defer cancel()
		snapshot, err := inventory(ctx, Target{Host: *host, Port: *port, Database: *database, ServerUUID: *serverUUID}, os.Getenv(*dsnEnv), *maxRows)
		if err != nil {
			return err
		}
		if err := newPrivateDirectory(*output); err != nil {
			return err
		}
		if err := writeJSONNew(filepath.Join(*output, "inventory.json"), snapshot); err != nil {
			return err
		}
		if err := writeJSONNew(filepath.Join(*output, "summary.json"), summarize(snapshot)); err != nil {
			return err
		}
		fmt.Printf("Read-only inventory saved; %d tables. This is a targeted snapshot, not a full database backup.\n", len(snapshot.Tables))
		return nil
	case "draft":
		snapshot, err := readSnapshot(*snapshotPath)
		if err != nil {
			return err
		}
		if *output == "" {
			return errors.New("draft requires a new --out JSON file")
		}
		return writeJSONNew(*output, draft(snapshot))
	case "validate":
		snapshot, err := readSnapshot(*snapshotPath)
		if err != nil {
			return err
		}
		var plan Plan
		if err := readJSON(*planPath, &plan); err != nil {
			return err
		}
		report, err := validatePlan(snapshot, plan, filepath.Dir(*planPath))
		if err != nil {
			return err
		}
		return json.NewEncoder(os.Stdout).Encode(report)
	default:
		return errors.New("unknown command; allowed commands: inventory, fingerprint, draft, validate")
	}
}

func readJSON(path string, target any) error {
	if path == "" {
		return errors.New("an explicit input JSON path is required")
	}
	file, err := os.Open(path)
	if err != nil {
		return err
	}
	defer file.Close()
	decoder := json.NewDecoder(file)
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(target); err != nil {
		return err
	}
	var extra any
	if err := decoder.Decode(&extra); err == nil {
		return errors.New("multiple JSON values are not allowed")
	} else if !errors.Is(err, io.EOF) {
		return err
	}
	return nil
}

func writeJSONNew(path string, value any) error {
	data, err := json.MarshalIndent(value, "", "  ")
	if err != nil {
		return err
	}
	file, err := os.OpenFile(path, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
	if err != nil {
		return err
	}
	_, writeErr := file.Write(append(data, '\n'))
	closeErr := file.Close()
	return errors.Join(writeErr, closeErr)
}

func newPrivateDirectory(path string) error {
	if err := os.Mkdir(path, 0700); err != nil {
		return err
	}
	if runtime.GOOS != "windows" {
		return nil
	}
	current, err := user.Current()
	if err != nil {
		return err
	}
	if !strings.HasPrefix(current.Uid, "S-1-") {
		return errors.New("could not determine current Windows SID for snapshot permissions")
	}
	if err := exec.Command("icacls", path, "/inheritance:r", "/grant:r", "*"+current.Uid+":(OI)(CI)F").Run(); err != nil {
		return errors.New("failed to restrict the new snapshot directory; no inventory was written")
	}
	return nil
}
