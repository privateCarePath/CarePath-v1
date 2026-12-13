#!/usr/bin/env bash
# HTTPS for a server inside the hospital, with no public domain.
# Creates the hospital's own certificate authority (once) and a server certificate for the names and
# addresses staff type in the browser. Install certs/ca.crt on every workstation as a trusted root
# (Windows: certlm.msc > Trusted Root Certification Authorities, or a group policy), then keep certs/ca.key
# OFF the server (USB in the hospital safe): it is only needed again to renew the server certificate.
#
#   deploy/make-certs.sh carepath.hospital.local 192.168.1.10
#
# Re-run with the same CA to renew (the server certificate lasts 825 days).
set -euo pipefail
[ $# -ge 1 ] || { echo "usage: $0 <hostname> [more hostnames or IP addresses]"; exit 1; }
dir="${CERT_DIR:-certs}"
mkdir -p "$dir"
cd "$dir"
umask 077

if [ ! -f ca.crt ]; then
  [ -f ca.key ] && { echo "ca.key exists without ca.crt: refusing to overwrite"; exit 1; }
  openssl req -x509 -new -newkey rsa:4096 -nodes -keyout ca.key -sha256 -days 3650 \
    -subj "/CN=CarePath Hospital CA/O=${CP_HOSPITAL_NAME:-Hospital}" \
    -addext "basicConstraints=critical,CA:TRUE,pathlen:0" -addext "keyUsage=critical,keyCertSign,cRLSign" -out ca.crt
  echo "Created the hospital CA (certs/ca.crt). Install it on every workstation."
fi
[ -f ca.key ] || { echo "certs/ca.key is needed to issue a server certificate (bring it from the safe)"; exit 1; }

san=""
for name in "$@"; do
  if [[ $name =~ ^[0-9]+(\.[0-9]+){3}$ ]]; then san+="IP:$name,"; else san+="DNS:$name,"; fi
done
san=${san%,}

openssl req -new -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -keyout server.key -subj "/CN=$1" -out server.csr
openssl x509 -req -in server.csr -CA ca.crt -CAkey ca.key -CAcreateserial -days 825 -sha256 -out server.crt \
  -extfile <(printf "subjectAltName=%s\nbasicConstraints=CA:FALSE\nkeyUsage=critical,digitalSignature\nextendedKeyUsage=serverAuth\n" "$san")
rm -f server.csr
chmod 644 ca.crt server.crt
# nginx runs as uid 101 inside its container: let only that user read the key.
if chown 101:101 server.key 2>/dev/null; then chmod 600 server.key; else chmod 644 server.key; echo "warning: run as root so server.key can be readable by nginx only"; fi
echo "Server certificate for: $san (valid 825 days)."
echo "Now move certs/ca.key off this server."
