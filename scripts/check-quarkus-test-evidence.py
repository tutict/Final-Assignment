"""Fail CI when required Quarkus integration suites are absent or skipped."""

import sys
from pathlib import Path
import xml.etree.ElementTree as ET

REQUIRED = {
    "AuthHttpIntegrationTest", "LedgerTransactionIntegrationTest",
    "LedgerControllersIntegrationTest", "RagProcessingIntegrationTest",
    "RagVersionIntegrationTest", "RagLeaseSchemaIntegrationTest",
    "RagIndexConflictIntegrationTest", "LedgerMigrationTest",
    "WorkflowSchemaMigrationTest", "AppealVersionMigrationTest",
    "RagSharedSchemaMigrationTest", "AuthoritativeReadIntegrationTest",
    "CacheDependencyIntegrationTest", "ProgressProtectionTest",
    "WorkflowConcurrencyTest", "TransactionBoundaryTest",
    "OffensePublicationIntegrationTest", "ForwardedLoginQuotaIntegrationTest",
}
ALLOWED_DISABLED = ("finalassignmentbackend.GenerateTestTokenTest", "generateTestToken()")


def main(directory: str) -> None:
    suites = [ET.parse(path).getroot() for path in Path(directory).glob("TEST-*.xml")]
    if not suites:
        raise SystemExit("No Quarkus test XML found")
    observed = set()
    passed = disabled = 0
    for suite in suites:
        cases = suite.findall("testcase")
        name = suite.attrib["name"].rsplit(".", 1)[-1]
        if name in REQUIRED and not cases:
            raise SystemExit(f"Required suite contains no executed cases: {name}")
        observed.add(name)
        for case in cases:
            identity = (case.attrib["classname"], case.attrib["name"])
            if case.find("failure") is not None or case.find("error") is not None:
                raise SystemExit(f"Failed Quarkus test: {identity}")
            if case.find("skipped") is not None:
                if identity != ALLOWED_DISABLED:
                    raise SystemExit(f"Unexpected skipped Quarkus test: {identity}")
                disabled += 1
            else:
                passed += 1
    missing = REQUIRED - observed
    if missing:
        raise SystemExit(f"Missing mandatory integration suites: {sorted(missing)}")
    print(f"Verified {passed} passed tests, {disabled} original disabled; all {len(REQUIRED)} mandatory integration suites executed")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Usage: check-quarkus-test-evidence.py TEST_XML_DIRECTORY")
    main(sys.argv[1])
