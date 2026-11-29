package pe.edu.pucp.tesis.spazia.devices.internal.fleet;

import java.util.UUID;

/** Puerto interno de la baja (SPEC-027 R1): retira todos los certificados del nodo; lo implementa el paquete de certificados. */
public interface NodeCertificateRevocation {

    /**
     * Revoca de inmediato y separa cada certificado que aún podría conectar al nodo y cierra su rotación abierta; devuelve cuántos revocó.
     * Corre en la transacción de la baja y lanza si el proveedor falla.
     */
    int revokeForDecommission(UUID nodeId);
}
