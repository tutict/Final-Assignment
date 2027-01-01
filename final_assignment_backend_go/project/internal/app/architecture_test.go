package app

import (
	"final_assignment_backend_go/project/internal/gozero/rag"
	"github.com/gin-gonic/gin"
	"go/ast"
	"go/parser"
	"go/token"
	"io/fs"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"testing"
)

func TestBusinessRegistrationDoesNotExecuteDatabaseWork(t *testing.T) {
	// A nil database makes accidental registration-time SQL fail immediately.
	RegisterHTTP(gin.New(), nil, nil, nil, rag.DisabledRuntime())
}

func TestBusinessArchitectureBoundaries(t *testing.T) {
	_, filename, _, ok := runtime.Caller(0)
	if !ok {
		t.Fatal("source path unavailable")
	}
	root := filepath.Dir(filepath.Dir(filename))
	graph := map[string][]string{}
	err := filepath.WalkDir(root, func(path string, entry fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if entry.IsDir() || !strings.HasSuffix(path, ".go") || strings.HasSuffix(path, "_test.go") {
			return nil
		}
		file, err := parser.ParseFile(token.NewFileSet(), path, nil, parser.ImportsOnly)
		if err != nil {
			return err
		}
		relative, err := filepath.Rel(root, filepath.Dir(path))
		if err != nil {
			return err
		}
		key := filepath.ToSlash(relative)
		if graph[key] == nil {
			graph[key] = []string{}
		}
		for _, item := range file.Imports {
			value, err := strconv.Unquote(item.Path.Value)
			if err != nil {
				return err
			}
			const prefix = "final_assignment_backend_go/project/internal/"
			if strings.HasPrefix(value, prefix) {
				graph[key] = append(graph[key], strings.TrimPrefix(value, prefix))
			}
		}
		return nil
	})
	if err != nil {
		t.Fatal(err)
	}
	visited := map[string]int{}
	var visit func(string)
	visit = func(key string) {
		if visited[key] == 1 {
			t.Fatalf("production dependency cycle at %s", key)
		}
		if visited[key] == 2 {
			return
		}
		visited[key] = 1
		for _, dependency := range graph[key] {
			if _, ok := graph[dependency]; ok {
				visit(dependency)
			}
		}
		visited[key] = 2
	}
	for key := range graph {
		visit(key)
	}
	t.Logf("inspected %d production internal packages", len(graph))
	// Inspect only production syntax; imports and executable call sites are the
	// boundary evidence, so comments and test fixtures cannot satisfy the gate.
	check := func(relative string, forbiddenImports, forbiddenCalls []string) {
		file, err := parser.ParseFile(token.NewFileSet(), filepath.Join(root, relative), nil, 0)
		if err != nil {
			t.Fatal(err)
		}
		for _, item := range file.Imports {
			value, _ := strconv.Unquote(item.Path.Value)
			for _, forbidden := range forbiddenImports {
				if strings.HasSuffix(value, forbidden) {
					t.Fatalf("%s imports forbidden authority %s", relative, value)
				}
			}
		}
		ast.Inspect(file, func(node ast.Node) bool {
			if call, ok := node.(*ast.CallExpr); ok {
				if selector, ok := call.Fun.(*ast.SelectorExpr); ok {
					for _, forbidden := range forbiddenCalls {
						if selector.Sel.Name == forbidden {
							t.Errorf("%s calls forbidden authority %s", relative, forbidden)
						}
					}
				}
			}
			return true
		})
	}
	check("service/auth/auth_service.go", []string{"/service/admin"}, []string{"DB", "Table", "Save", "Create"})
	check("app/http.go", nil, []string{"EnsureTable", "AutoMigrate", "Exec"})
	check("handler/driver_information_controller.go", nil, []string{"UpdateUser", "Save"})
}
