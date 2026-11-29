# Grupos de seguridad (SPEC-007 R14; D-13, INV-14, PV-07 (h)). La instancia solo recibe
# de la CDN; la base solo de la instancia y no tiene salida. Sin SSH: Session Manager.

locals {
  # Mientras AA-04 siga abierta, el origen sirve HTTP:80 solo a la CDN (R30, ADR-0007).
  origin_http_open = true
}

resource "aws_security_group" "core" {
  name        = local.names.core_sg
  description = "Instancia del nucleo: entrada solo desde la CDN"
  vpc_id      = aws_vpc.this.id

  tags = { Name = local.names.core_sg }
}

# La lista de prefijos de la CDN cuenta por sus entradas (~55) y el tope por grupo es 60: el
# puerto 80 va en un segundo grupo, con el mismo alcance que R14 (decision del orquestador, C16).
resource "aws_security_group" "core_http" {
  count = local.origin_http_open ? 1 : 0

  name        = local.names.core_http_sg
  description = "Instancia del nucleo: HTTP:80 solo desde la CDN (R30)"
  vpc_id      = aws_vpc.this.id

  tags = { Name = local.names.core_http_sg }
}

resource "aws_security_group" "db" {
  name        = local.names.db_sg
  description = "Base de datos: 5432 solo desde la instancia del nucleo"
  vpc_id      = aws_vpc.this.id

  tags = { Name = local.names.db_sg }
}

resource "aws_vpc_security_group_ingress_rule" "core_https_from_cdn" {
  security_group_id = aws_security_group.core.id
  description       = "HTTPS desde la lista de prefijos de la CDN"
  prefix_list_id    = data.aws_ec2_managed_prefix_list.cdn_origin.id
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
}

resource "aws_vpc_security_group_ingress_rule" "core_http_from_cdn" {
  count = local.origin_http_open ? 1 : 0

  security_group_id = aws_security_group.core_http[0].id
  description       = "HTTP:80 desde la lista de prefijos de la CDN mientras AA-04 siga abierta"
  prefix_list_id    = data.aws_ec2_managed_prefix_list.cdn_origin.id
  ip_protocol       = "tcp"
  from_port         = 80
  to_port           = 80
}

# F5 (ADR-0027, SPEC-028 R6): api.telegram.org y la fuente oficial del IUV usan HTTPS y salen por esta regla; los
# grupos de seguridad no filtran por nombre, así que no se agrega otra (la descripción no se cambia: reemplazaría la regla).
resource "aws_vpc_security_group_egress_rule" "core_https_out" {
  security_group_id = aws_security_group.core.id
  description       = "HTTPS a servicios de AWS y proveedores (riesgo aceptado en D-13)"
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
}

resource "aws_vpc_security_group_egress_rule" "core_to_db" {
  security_group_id            = aws_security_group.core.id
  description                  = "PostgreSQL hacia la base"
  referenced_security_group_id = aws_security_group.db.id
  ip_protocol                  = "tcp"
  from_port                    = 5432
  to_port                      = 5432
}

resource "aws_vpc_security_group_ingress_rule" "db_from_core" {
  security_group_id            = aws_security_group.db.id
  description                  = "PostgreSQL desde la instancia del nucleo"
  referenced_security_group_id = aws_security_group.core.id
  ip_protocol                  = "tcp"
  from_port                    = 5432
  to_port                      = 5432
}
