#!/usr/bin/env python3
"""
validate-ci-workflow.py - Validates GitHub Actions CI Workflow for DeltaFlow.
Verifies YAML syntax, required jobs, step sequences, and parallel execution graph
per specs/012-production-hardening-ci/contracts/ci-workflow-spec.yaml.
"""
import sys
from pathlib import Path

try:
    import yaml
except ImportError:
    print("Error: PyYAML is required. Run 'pip install pyyaml'.", file=sys.stderr)
    sys.exit(1)


def validate_ci_workflow(workflow_path: Path):
    if not workflow_path.exists():
        print(f"FAILED: CI workflow file not found at {workflow_path}", file=sys.stderr)
        return False

    with open(workflow_path, "r", encoding="utf-8") as f:
        try:
            workflow = yaml.safe_load(f)
        except yaml.YAMLError as exc:
            print(f"FAILED: Invalid YAML in {workflow_path}: {exc}", file=sys.stderr)
            return False

    print(f"✓ Loaded {workflow_path} successfully as valid YAML")

    # 1. Validate Workflow Name & Triggers
    assert "name" in workflow, "Missing 'name' in workflow"
    print(f"✓ Workflow name: {workflow['name']}")

    triggers = workflow.get("on") or workflow.get(True, {})
    if isinstance(triggers, list):
        triggers = {t: {} for t in triggers}
    assert "push" in triggers, "Missing 'push' trigger"
    assert "pull_request" in triggers, "Missing 'pull_request' trigger"
    print("✓ Triggers: push and pull_request present")

    # 2. Validate Jobs
    jobs = workflow.get("jobs", {})
    required_jobs = ["lint-and-compile", "frontend-build", "test", "package"]
    for rj in required_jobs:
        assert rj in jobs, f"Missing required job '{rj}' in workflow jobs: {list(jobs.keys())}"
    print(f"✓ All required jobs present: {list(jobs.keys())}")

    # 3. Validate Parallel Execution: frontend-build and lint-and-compile
    frontend_job = jobs["frontend-build"]
    compile_job = jobs["lint-and-compile"]

    assert "needs" not in frontend_job or not frontend_job["needs"], (
        "frontend-build MUST run in parallel (should have no 'needs' dependency)"
    )
    assert "needs" not in compile_job or not compile_job["needs"], (
        "lint-and-compile MUST have no 'needs' dependency"
    )
    print("✓ Parallel execution verified: frontend-build and lint-and-compile have no blocking dependencies")

    # 4. Validate frontend-build Job Configuration & Steps
    assert frontend_job.get("runs-on") == "ubuntu-latest", f"frontend-build runs-on should be ubuntu-latest, got {frontend_job.get('runs-on')}"

    steps = frontend_job.get("steps", [])
    step_descriptions = [s.get("name", "") for s in steps]
    print(f"✓ frontend-build steps found: {step_descriptions}")

    # Check setup-node
    setup_node_step = next((s for s in steps if "setup-node" in s.get("uses", "")), None)
    assert setup_node_step is not None, "frontend-build must include actions/setup-node step"
    node_with = setup_node_step.get("with", {})
    assert str(node_with.get("node-version")) == "20", f"setup-node node-version must be '20', got {node_with.get('node-version')}"
    assert node_with.get("cache") == "npm", f"setup-node cache must be 'npm', got {node_with.get('cache')}"
    assert "package-lock.json" in str(node_with.get("cache-dependency-path", "")), (
        f"setup-node cache-dependency-path must reference package-lock.json, got {node_with.get('cache-dependency-path')}"
    )
    print("✓ setup-node step verified (Node 20, npm cache)")

    # Check npm ci step
    npm_ci_step = next((s for s in steps if "npm ci" in s.get("run", "")), None)
    assert npm_ci_step is not None, "frontend-build must include an 'npm ci' step"
    assert npm_ci_step.get("working-directory") == "frontend", (
        f"npm ci step working-directory must be 'frontend', got {npm_ci_step.get('working-directory')}"
    )
    print("✓ 'npm ci' step verified with working-directory: frontend")

    # Check npm run build step
    build_step = next((s for s in steps if "npm run build" in s.get("run", "")), None)
    assert build_step is not None, "frontend-build must include an 'npm run build' step"
    assert build_step.get("working-directory") == "frontend", (
        f"npm run build step working-directory must be 'frontend', got {build_step.get('working-directory')}"
    )
    print("✓ 'npm run build' step verified with working-directory: frontend")

    # 5. Validate Pipeline Dependency Ordering
    test_job = jobs["test"]
    assert test_job.get("needs") == "lint-and-compile" or "lint-and-compile" in test_job.get("needs", []), (
        "test job must depend on lint-and-compile"
    )

    package_job = jobs["package"]
    assert package_job.get("needs") == "test" or "test" in package_job.get("needs", []), (
        "package job must depend on test"
    )
    print("✓ Job dependency order verified: (lint-and-compile || frontend-build) -> test -> package")

    print("\nSUCCESS: All CI workflow validation checks passed 100%.")
    return True


if __name__ == "__main__":
    repo_root = Path(__file__).resolve().parent.parent
    ci_file = repo_root / ".github" / "workflows" / "ci.yml"
    success = validate_ci_workflow(ci_file)
    sys.exit(0 if success else 1)
