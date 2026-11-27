# Prepara SPAZIA_NODE_CERT_DIR para los nodos emulados de la QA de F3-08 (qa-f3-pv04 y qa-f3-cp16).
# Por nodo: <id>.cert.pem (certificado publico desde IoT), <id>.private.key (copia de la clave de provision, sin leerla ni imprimirla)
# y AmazonRootCA1.pem. No imprime secretos: solo nombres y tamanos.
# Uso (terminal del tesista):  powershell -File tools\measure\f3-08-prepare-certs.ps1
$ErrorActionPreference = "Stop"
$env:AWS_PAGER = ""
$W = Join-Path $env:TEMP "spazia-measure\f3-08"
$Keys = Join-Path $W "keys"
$Out = Join-Path $W "certs"
$Ids = @("1d085acf-c136-4f51-a9d0-54df511638dc", "b8ad6df9-2dd4-4add-8e10-54414e6f8583")  # qa-f3-pv04, qa-f3-cp16
New-Item -ItemType Directory -Force -Path $Out | Out-Null
foreach ($id in $Ids) {
    $principal = aws --profile spazia-deploy --region us-east-1 iot list-thing-principals --thing-name $id --query "principals[0]" --output text
    if (-not $principal -or $principal -eq "None") { throw "sin certificado asociado al thing $id" }
    $certId = $principal.Split("/")[-1]
    $pem = aws --profile spazia-deploy --region us-east-1 iot describe-certificate --certificate-id $certId --query "certificateDescription.certificatePem" --output text
    Set-Content -Path (Join-Path $Out "$id.cert.pem") -Value $pem -Encoding ascii
    Copy-Item -Path (Join-Path $Keys "$id.key") -Destination (Join-Path $Out "$id.private.key") -Force
    "{0}: cert {1} bytes, clave {2} bytes" -f $id, (Get-Item (Join-Path $Out "$id.cert.pem")).Length, (Get-Item (Join-Path $Out "$id.private.key")).Length
}
Invoke-WebRequest -Uri "https://www.amazontrust.com/repository/AmazonRootCA1.pem" -OutFile (Join-Path $Out "AmazonRootCA1.pem")
"SPAZIA_NODE_CERT_DIR=$Out"
