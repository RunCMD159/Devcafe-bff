#!/bin/bash
# Bereitschaft über den Management-Port, der nur im Container genutzt wird. Das Image bringt kein curl mit.
exec 3<>/dev/tcp/127.0.0.1/9000 || exit 1
printf 'GET /health/ready HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n' >&3
read -r -t 4 zeile <&3 || exit 1
[[ $zeile == *" 200 "* ]]
