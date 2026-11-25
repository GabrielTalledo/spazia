# PostgreSQL 18 local con pg_partman y pg_cron (RNF-21, D-18); btree_gist viene con las extensiones contrib.
# La imagen oficial ya trae el repositorio PGDG; solo se agregan los dos paquetes.
FROM postgres:18-trixie@sha256:c699303802144847d238196173655dbbecf7a96aeca1565f2b02eb671a1f0b6b

RUN apt-get update \
    && apt-get install -y --no-install-recommends postgresql-18-partman postgresql-18-cron \
    && rm -rf /var/lib/apt/lists/*
