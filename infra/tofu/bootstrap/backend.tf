# Estado remoto parcial en el depósito que crea este mismo conjunto (SPEC-003
# R36). El depósito y la región se pasan con -backend-config; la clave es fija.
# Primera vez y migración desde local: README.md, «Paso de local a s3».
terraform {
  backend "s3" {
    key          = "bootstrap/terraform.tfstate"
    encrypt      = true
    use_lockfile = true
  }
}
