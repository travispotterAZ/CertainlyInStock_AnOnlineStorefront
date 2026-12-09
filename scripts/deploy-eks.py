#!/usr/bin/env python3
"""Publish CertainlyInStock images and deploy the development stack to EKS."""

import argparse
import json
import re
import secrets
import shlex
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

from eks_manifests import APP, PARENT, SECRET, SECRET_KEYS, image_sources, manifests, resource, resource_list

EBS_ADDON = "aws-ebs-csi-driver"
EBS_POLICY = "arn:aws:iam::aws:policy/AmazonEBSCSIDriverPolicyV2"
PLATFORM = "linux/amd64"


class CommandError(RuntimeError):
    def __init__(self, result):
        self.detail = (result.stderr or "").strip()
        super().__init__(f"{shlex.join(result.args)} failed ({result.returncode})"
                         + (f"\n{self.detail}" if self.detail else ""))


def run(*command, input_text=None, capture=False):
    result = subprocess.run(command, input=input_text, text=True, capture_output=capture)
    if result.returncode:
        raise CommandError(result)
    return result.stdout.strip() if capture else None


def aws(args, *command, capture=False):
    return run("aws", "--profile", args.profile, "--region", args.region,
               "--no-cli-pager", *command, capture=capture)


def registry_for(args):
    account = aws(args, "sts", "get-caller-identity", "--query", "Account", "--output", "text", capture=True)
    if not re.fullmatch(r"[0-9]{12}", account):
        raise RuntimeError("AWS did not return a valid project account ID")
    return f"{account}.dkr.ecr.{args.region}.amazonaws.com"


def ensure_repository(args, name):
    try:
        aws(args, "ecr", "describe-repositories", "--repository-names", name, capture=True)
    except CommandError as error:
        if "RepositoryNotFoundException" not in error.detail:
            raise
        try:
            aws(args, "ecr", "create-repository", "--repository-name", name, capture=True)
        except CommandError as create_error:
            if "RepositoryAlreadyExistsException" not in create_error.detail:
                raise


def publish(args, registry, sources):
    password = aws(args, "ecr", "get-login-password", capture=True)
    run("docker", "login", "--username", "AWS", "--password-stdin", registry, input_text=password + "\n")
    del password
    images = {}
    with tempfile.TemporaryDirectory(prefix="certainlyinstock-build-") as directory:
        for name, context in sources.items():
            repository = f"{APP}/{name}"
            ensure_repository(args, repository)
            address = f"{registry}/{repository}"
            image = f"{address}:{args.tag}"
            metadata = Path(directory) / f"{name}.json"
            print(f"Building and pushing {image} for {PLATFORM}", flush=True)
            run("docker", "buildx", "build", "--platform", PLATFORM, "--tag", image,
                "--metadata-file", str(metadata), "--push", str(context))
            digest = json.loads(metadata.read_text()).get("containerimage.digest", "")
            images[name] = immutable_image(address, args.tag, digest)
    return images


def immutable_image(address, tag, digest):
    if not re.fullmatch(r"sha256:[a-f0-9]{64}", digest):
        raise RuntimeError(f"No valid image digest was returned for {address}:{tag}")
    return f"{address}@{digest}"


def image_refs(args, registry, sources):
    images = {}
    for name in sources:
        repository = f"{APP}/{name}"
        address = f"{registry}/{repository}"
        if args.action == "render":
            images[name] = f"{address}:{args.tag}"
            continue
        digest = aws(args, "ecr", "describe-images", "--repository-name", repository,
                     "--image-ids", f"imageTag={args.tag}", "--query", "imageDetails[0].imageDigest",
                     "--output", "text", capture=True)
        images[name] = immutable_image(address, args.tag, digest)
    return images


def eksctl(args, *command):
    run("eksctl", *command, "--profile", args.profile)


def cluster_config(args):
    return {
        "apiVersion": "eksctl.io/v1alpha5",
        "kind": "ClusterConfig",
        "metadata": {"name": args.cluster, "region": args.region},
        "iam": {"withOIDC": True},
        "addons": [{"name": EBS_ADDON, "attachPolicyARNs": [EBS_POLICY]}],
    }


def describe_cluster(args):
    try:
        return json.loads(aws(args, "eks", "describe-cluster", "--name", args.cluster,
                              "--output", "json", capture=True))["cluster"]
    except CommandError as error:
        if "ResourceNotFoundException" not in error.detail:
            raise
        return None


def ensure_cluster(args):
    cluster = describe_cluster(args)
    config = cluster_config(args)
    with tempfile.TemporaryDirectory(prefix="certainlyinstock-eks-") as directory:
        config_file = Path(directory) / "cluster.json"
        if cluster is None:
            print(f"Creating {args.cluster} in {args.region} with one {args.node_type} worker", flush=True)
            config["vpc"] = {"nat": {"gateway": "Disable"}}
            config["managedNodeGroups"] = [{"name": "dev-workers", "instanceType": args.node_type,
                                            "desiredCapacity": 1, "minSize": 1, "maxSize": 1,
                                            "privateNetworking": False, "volumeSize": 30,
                                            "volumeType": "gp3", "volumeEncrypted": True}]
            config_file.write_text(json.dumps(config))
            eksctl(args, "create", "cluster", "--config-file", str(config_file), "--write-kubeconfig=false")
        else:
            print(f"Reusing {args.cluster} in {args.region}", flush=True)
            aws(args, "eks", "wait", "cluster-active", "--name", args.cluster)
            addons = json.loads(aws(args, "eks", "list-addons", "--cluster-name", args.cluster,
                                     "--output", "json", capture=True))["addons"]
            if EBS_ADDON not in addons:
                eksctl(args, "utils", "associate-iam-oidc-provider", "--cluster", args.cluster,
                       "--region", args.region, "--approve")
                config_file.write_text(json.dumps(config))
                eksctl(args, "create", "addon", "--config-file", str(config_file))

    aws(args, "eks", "wait", "addon-active", "--cluster-name", args.cluster, "--addon-name", EBS_ADDON)
    args.kubeconfig.parent.mkdir(parents=True, exist_ok=True)
    aws(args, "eks", "update-kubeconfig", "--name", args.cluster, "--kubeconfig", str(args.kubeconfig))
    kubectl(args, "wait", "--for=condition=Ready", "nodes", "--selector=kubernetes.io/arch=amd64", "--timeout=5m")


def kubectl(args, *command, payload=None, capture=False):
    return run("kubectl", "--kubeconfig", str(args.kubeconfig), "--namespace", args.namespace,
               *command, input_text=json.dumps(payload) if payload is not None else None, capture=capture)


def apply(args, resources):
    kubectl(args, "apply", "-f", "-", payload=resource_list(resources))


def ensure_credentials(args):
    credential_names = set(SECRET_KEYS.values())
    secret = resource("Secret", SECRET, args.namespace, type="Opaque", immutable=True,
                      stringData={name: secrets.token_urlsafe(32) for name in sorted(credential_names)})
    try:
        kubectl(args, "create", "-f", "-", payload=secret, capture=True)
    except CommandError as error:
        if "AlreadyExists" not in error.detail:
            raise
        keys = kubectl(args, "get", "secret", SECRET,
                       "-o", "go-template={{range $key, $value := .data}}{{println $key}}{{end}}",
                       capture=True)
        if not credential_names.issubset(keys.splitlines()):
            raise RuntimeError(f"Existing Secret {SECRET} is missing required keys")


def wait_for_workloads(args, resources):
    apply(args, resources)
    for item in resources:
        name = item["metadata"]["name"]
        kubectl(args, "rollout", "status", f"deployment/{name}", "--timeout=15m")


def deploy(args, shared, job, workloads):
    ensure_cluster(args)
    job_name = job["metadata"]["name"]
    try:
        apply(args, shared)
        ensure_credentials(args)
        infrastructure, identity, application = workloads
        wait_for_workloads(args, infrastructure)
        apply(args, [job])
        try:
            kubectl(args, "wait", "--for=condition=Complete", f"job/{job_name}", "--timeout=11m")
        except CommandError:
            try:
                kubectl(args, "logs", f"job/{job_name}", "--all-containers=true")
            except CommandError as log_error:
                print(log_error, file=sys.stderr)
            raise
        wait_for_workloads(args, identity)
        wait_for_workloads(args, application)
    except CommandError:
        subprocess.run(["kubectl", "--kubeconfig", str(args.kubeconfig), "--namespace", args.namespace,
                        "get", "pods,pvc,jobs", "-o", "wide"], check=False)
        raise

    kube = shlex.join(["kubectl", "--kubeconfig", str(args.kubeconfig), "--namespace", args.namespace])
    print("\nOpen these port forwards in separate terminals, then visit http://localhost:5173:")
    print(f"  {kube} port-forward svc/frontend 5173:8080")
    print(f"  {kube} port-forward svc/keycloak 8180:8080")


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("publish", "render", "deploy", "all"),
                        help="publish images, render manifests offline, deploy published images, or do both")
    parser.add_argument("--profile", default=APP, help="AWS CLI profile (default: certainlyinstock)")
    parser.add_argument("--region", default="us-east-2", help="the AWS project's assigned region (default: us-east-2)")
    parser.add_argument("--cluster", default=f"{APP}-dev-cluster")
    parser.add_argument("--namespace", default=APP)
    parser.add_argument("--node-type", default="m7i-flex.large", help="amd64 instance type for a new cluster")
    parser.add_argument("--tag", default="v1", help="ECR image tag (default: v1)")
    parser.add_argument("--registry", help="registry hostname for offline rendering")
    parser.add_argument("--kubeconfig", type=Path, help="isolated kubeconfig for the target cluster")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}", args.tag):
        parser.error("--tag must be a valid Docker image tag")
    if not re.fullmatch(r"[a-z0-9](?:[-a-z0-9]{0,61}[a-z0-9])?", args.namespace):
        parser.error("--namespace must be a valid Kubernetes namespace")
    if not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)+", args.region):
        parser.error("--region must be a valid AWS region code")
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9-]{0,99}", args.cluster):
        parser.error("--cluster must be a valid eksctl cluster name")
    if args.action == "render":
        if not args.registry or not re.fullmatch(r"[a-z0-9][a-z0-9.-]*", args.registry):
            parser.error("render requires --registry HOSTNAME")
    elif args.registry:
        parser.error("--registry applies to offline rendering only")
    if args.kubeconfig is None:
        args.kubeconfig = Path.home() / ".kube" / f"{args.cluster}-{args.region}"
    args.kubeconfig = args.kubeconfig.expanduser().resolve()
    return args


def main():
    args = parse_args()
    commands = ["docker"]
    if args.action != "render":
        commands.append("aws")
    if args.action in ("all", "deploy"):
        commands.extend(("eksctl", "kubectl"))
    missing = [command for command in commands if not shutil.which(command)]
    if missing:
        raise RuntimeError(f"Required commands missing from PATH: {', '.join(missing)}")

    services = json.loads(run("docker", "compose", "-f", str(PARENT / "docker-compose.yml"),
                              "config", "--format", "json", capture=True))["services"]
    sources = image_sources(services)
    registry = args.registry if args.action == "render" else registry_for(args)
    if args.action in ("publish", "all"):
        images = publish(args, registry, sources)
    else:
        images = image_refs(args, registry, sources)
    if args.action != "publish":
        shared, job, workloads = manifests(services, images, args.namespace)
        if args.action == "render":
            items = [*shared, *workloads[0], job, *workloads[1], *workloads[2]]
            print(json.dumps(resource_list(items), indent=2))
        else:
            deploy(args, shared, job, workloads)


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError) as error:
        sys.exit(str(error))
