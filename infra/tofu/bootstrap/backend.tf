# El conjunto bootstrap crea el almacenamiento del estado remoto, por lo que su
# propio estado empieza en local y se migra al depósito creado (F1, tras AA-18).
terraform {
  backend "local" {}
}
