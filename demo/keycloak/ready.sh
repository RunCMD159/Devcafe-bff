#!/bin/bash
# Readiness via the management port, which is used only inside the container. The image ships no curl.
exec 3<>/dev/tcp/127.0.0.1/9000 || exit 1
printf 'GET /health/ready HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n' >&3
read -r -t 4 line <&3 || exit 1
[[ $line == *" 200 "* ]]
