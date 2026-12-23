#!/bin/bash
set -euo pipefail
cd /opt/minecraft-survival
test -r /var/lib/aicraft-approvals/public.der
test -p console.fifo
exec 3<>console.fifo
exec /usr/lib/jvm/java-21-openjdk-amd64/bin/java \
  -Xms512M -Xmx2G -Djava.awt.headless=true -Daicraft.items.webSearch=false \
  -Daicraft.releaseKeys=/var/lib/aicraft-approvals \
  @libraries/net/neoforged/neoforge/21.1.241/unix_args.txt nogui <&3
