FROM postgres:16-alpine
RUN apk add --no-cache age tzdata
COPY backup.sh restore.sh /usr/local/bin/
RUN chmod 755 /usr/local/bin/backup.sh /usr/local/bin/restore.sh
USER postgres
HEALTHCHECK --interval=10m --timeout=10s --start-period=30m \
  CMD sh -c 'last=$(cat "${CP_BACKUP_DIR:-/backups}/last-success" 2>/dev/null || echo 0); [ $(( $(date +%s) - last )) -lt 93600 ]'
ENTRYPOINT ["/usr/local/bin/backup.sh"]
CMD ["schedule"]
