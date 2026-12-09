"""Render the CertainlyInStock Compose stack as Kubernetes resources."""

import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PARENT = ROOT / "parent"
APP = "certainlyinstock"
STORAGE_CLASS = f"{APP}-gp3"
SECRET = f"{APP}-credentials"

INFRASTRUCTURE = ("database", "configserver", "artemis", "mailpit", "zipkin")
IDENTITY = ("eureka1", "eureka2", "eureka3", "keycloak")
MEMORY = {
    "database": ("256Mi", "512Mi"),
    "artemis": ("256Mi", "640Mi"),
    "keycloak": ("448Mi", "768Mi"),
    "mailpit": ("32Mi", "96Mi"),
    "zipkin": ("192Mi", "384Mi"),
    "frontend": ("32Mi", "96Mi"),
}
SECRET_KEYS = {
    "POSTGRES_PASSWORD": "postgres-password",
    "PGPASSWORD": "postgres-password",
    "SPRING_DATASOURCE_PASSWORD": "postgres-password",
    "KC_DB_PASSWORD": "postgres-password",
    "ARTEMIS_PASSWORD": "artemis-password",
    "KC_BOOTSTRAP_ADMIN_PASSWORD": "keycloak-admin-password",
    "KEYCLOAK_CLIENT_SECRET": "keycloak-client-secret",
    "DEMO_ADMIN_PASSWORD": "demo-admin-password",
    "DEMO_CUSTOMER_PASSWORD": "demo-customer-password",
}


def image_sources(services):
    """Return one Docker build context per application image, including the storefront."""
    sources = {}
    for service in services.values():
        if "build" in service:
            context = Path(service["build"]["context"])
            sources[context.name] = context
    return {**sources, "frontend": ROOT / "frontend"}


def resource(kind, name, namespace=None, api_version="v1", **fields):
    metadata = {"name": name, "labels": {"app.kubernetes.io/part-of": APP}}
    if namespace is not None:
        metadata["namespace"] = namespace
    return {"apiVersion": api_version, "kind": kind, "metadata": metadata, **fields}


def resource_list(resources):
    return {"apiVersion": "v1", "kind": "List", "items": list(resources)}


def content_hash(data):
    return hashlib.sha256(json.dumps(data, sort_keys=True).encode()).hexdigest()[:12]


def config_map(name, namespace, data):
    return resource("ConfigMap", name, namespace, data=data, immutable=True)


def config_mount(name, path, filename):
    volume = {"name": "config", "configMap": {"name": name}}
    mount = {"name": "config", "mountPath": path, "subPath": filename, "readOnly": True}
    return volume, mount


def claim(name, namespace, size):
    return resource("PersistentVolumeClaim", name, namespace, spec={
        "storageClassName": STORAGE_CLASS,
        "accessModes": ["ReadWriteOnce"],
        "resources": {"requests": {"storage": size}},
    })


def with_storage(pod, claim_name, path, group):
    pod.setdefault("volumes", []).append({
        "name": "data", "persistentVolumeClaim": {"claimName": claim_name},
    })
    pod["containers"][0].setdefault("volumeMounts", []).append({
        "name": "data", "mountPath": path,
    })
    pod["securityContext"] = {"fsGroup": group, "fsGroupChangePolicy": "OnRootMismatch"}


def environment(values):
    variables = []
    for name, value in values.items():
        if name in SECRET_KEYS:
            variables.append({"name": name, "valueFrom": {"secretKeyRef": {
                "name": SECRET, "key": SECRET_KEYS[name],
            }}})
        else:
            variables.append({"name": name, "value": value})
    return variables


def make_pod(name, service, image, values, volumes=(), mounts=(), probe=None):
    request, limit = MEMORY.get(name, ("192Mi", "416Mi"))
    container = {
        "name": name,
        "image": image,
        "env": environment(values),
        "ports": [{"containerPort": port["target"]} for port in service.get("ports", [])],
        "resources": {"requests": {"cpu": "50m", "memory": request}, "limits": {"memory": limit}},
    }
    if service.get("command"):
        container["args"] = service["command"]
    if mounts:
        container["volumeMounts"] = list(mounts)
    if probe:
        container["readinessProbe"] = {**probe, "periodSeconds": 5, "timeoutSeconds": 3}
    pod = {
        "automountServiceAccountToken": False,
        "containers": [container],
        "nodeSelector": {"kubernetes.io/arch": "amd64"},
    }
    if volumes:
        pod["volumes"] = list(volumes)
    return pod


def http_probe(path, port=8080):
    return {"httpGet": {"path": path, "port": port}}


def deployment(name, namespace, pod):
    labels = {"app.kubernetes.io/name": name, "app.kubernetes.io/part-of": APP}
    return resource("Deployment", name, namespace, "apps/v1", spec={
        "replicas": 1,
        "progressDeadlineSeconds": 900,
        "strategy": {"type": "Recreate"},
        "selector": {"matchLabels": labels},
        "template": {"metadata": {"labels": labels}, "spec": pod},
    })


def network_service(name, namespace, ports):
    spec = {
        "type": "ClusterIP",
        "selector": {"app.kubernetes.io/name": name, "app.kubernetes.io/part-of": APP},
        "ports": [{"name": f"tcp-{port}", "port": port, "targetPort": port} for port in ports],
    }
    if name in ("eureka1", "eureka2", "eureka3"):
        spec["publishNotReadyAddresses"] = True
    return resource("Service", name, namespace, spec=spec)


def realm_config():
    realm = json.loads((PARENT / "keycloak/realm-export.json").read_text())
    for client in realm["clients"]:
        if client["clientId"] == "auth-service":
            client["secret"] = "${KEYCLOAK_CLIENT_SECRET}"
    for user in realm["users"]:
        if user["username"] == "admin@certainlyinstock.local":
            user["credentials"][0]["value"] = "${DEMO_ADMIN_PASSWORD}"
        if user["username"] == "customer@certainlyinstock.local":
            user["credentials"][0]["value"] = "${DEMO_CUSTOMER_PASSWORD}"
    return {"certainlyinstock-realm.json": json.dumps(realm, indent=2)}


def database_job(service, namespace):
    sql = {file.name: file.read_text() for file in (PARENT / "database").glob("*.sql")}
    sql["eks-init.sql"] = (
        "SELECT 'CREATE DATABASE keycloak_db' WHERE NOT EXISTS "
        "(SELECT FROM pg_database WHERE datname = 'keycloak_db')\\gexec\n"
        "\\ir run-all.sql\n"
    )
    name = f"db-init-{content_hash(sql)}"
    volume = {"name": "sql", "configMap": {"name": name}}
    mount = {"name": "sql", "mountPath": "/sql", "readOnly": True}
    args = [*service["command"][:-1], "/sql/eks-init.sql"]
    pod = make_pod("db-init", {**service, "command": args}, service["image"],
                   service["environment"], [volume], [mount])
    pod["restartPolicy"] = "Never"
    job = resource("Job", name, namespace, "batch/v1", spec={
        "backoffLimit": 3,
        "activeDeadlineSeconds": 600,
        "template": {"spec": pod},
    })
    return config_map(name, namespace, sql), job


def manifests(services, images, namespace):
    storage = resource("StorageClass", STORAGE_CLASS, api_version="storage.k8s.io/v1",
                       provisioner="ebs.csi.aws.com", volumeBindingMode="WaitForFirstConsumer",
                       allowVolumeExpansion=True, parameters={"type": "gp3", "encrypted": "true"})
    sql_config, job = database_job(services["db-init"], namespace)
    broker_data = {"broker.properties": (PARENT / "artemis/broker.properties").read_text()}
    broker = config_map(f"artemis-{content_hash(broker_data)}", namespace, broker_data)
    realm_data = realm_config()
    realm = config_map(f"keycloak-{content_hash(realm_data)}", namespace, realm_data)
    add_frontend = {**services, "frontend": {"ports": [{"target": 8080}]}}
    shared = [resource("Namespace", namespace), storage, sql_config, broker, realm,
              claim("postgres-data", namespace, "10Gi"), claim("artemis-data", namespace, "5Gi")]
    workloads = {}

    for name, service in add_frontend.items():
        if name == "db-init":
            continue
        values = dict(service.get("environment", {}))
        ports = [port["target"] for port in service["ports"]]
        shared.append(network_service(name, namespace, ports))
        image, probe, volumes, mounts = service.get("image"), None, [], []

        if "build" in service:
            image = images[Path(service["build"]["context"]).name]
            values["JAVA_TOOL_OPTIONS"] = "-XX:MaxRAMPercentage=55"
            path = "/auth-service/database" if name == "configserver" else "/actuator/health"
            probe = http_probe(path)
        if name == "auth-service":
            values["KEYCLOAK_CLIENT_SECRET"] = ""
        if name == "database":
            values["PGDATA"] = "/var/lib/postgresql/data/pgdata"
            probe = {"exec": {"command": ["pg_isready", "-h", "127.0.0.1", "-U", values["POSTGRES_USER"]]}}
        if name == "artemis":
            path = "/var/lib/artemis-instance/etc-override/broker.properties"
            volume, mount = config_mount(broker["metadata"]["name"], path, "broker.properties")
            volumes.append(volume)
            mounts.append(mount)
            values["JAVA_ARGS_APPEND"] = "-Xms128m -Xmx320m"
            probe = {"tcpSocket": {"port": 61616}}
        if name == "keycloak":
            filename = "certainlyinstock-realm.json"
            volume, mount = config_mount(realm["metadata"]["name"], f"/opt/keycloak/data/import/{filename}", filename)
            volumes.append(volume)
            mounts.append(mount)
            values.update(KC_DB="postgres", KC_DB_URL="jdbc:postgresql://database:5432/keycloak_db",
                          KC_DB_USERNAME=services["database"]["environment"]["POSTGRES_USER"], KC_DB_PASSWORD="",
                          KEYCLOAK_CLIENT_SECRET="", DEMO_ADMIN_PASSWORD="", DEMO_CUSTOMER_PASSWORD="")
            probe = http_probe("/health/ready", 9000)
        if name in ("mailpit", "zipkin"):
            probe = {"tcpSocket": {"port": ports[0]}}
        if name == "frontend":
            image, probe = images[name], http_probe("/")

        pod = make_pod(name, service, image, values, volumes, mounts, probe)
        if name == "database":
            with_storage(pod, "postgres-data", "/var/lib/postgresql/data", 999)
        if name == "artemis":
            with_storage(pod, "artemis-data", "/var/lib/artemis-instance/data", 1001)
        workloads[name] = deployment(name, namespace, pod)

    backend = [name for name in workloads if name not in (*INFRASTRUCTURE, *IDENTITY, "frontend")]
    groups = (INFRASTRUCTURE, IDENTITY, (*backend, "frontend"))
    return shared, job, [[workloads[name] for name in group] for group in groups]
