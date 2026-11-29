package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import software.amazon.awssdk.services.iot.IotClient;
import software.amazon.awssdk.services.iot.model.AbortAction;
import software.amazon.awssdk.services.iot.model.AbortCriteria;
import software.amazon.awssdk.services.iot.model.JobExecutionFailureType;
import software.amazon.awssdk.services.iot.model.ResourceNotFoundException;
import software.amazon.awssdk.services.iot.model.TargetSelection;

/**
 * Adaptador de AWS IoT Jobs (D-07, RNF-12). Usa solo {@code CreateJob}, {@code CancelJob} y {@code DescribeJobExecution}. Sin cuenta o
 * rol de prefirmado configurados no crea trabajos: el nodo no podría descargar el artefacto.
 */
class AwsJobsGateway implements JobsGateway {

    private final IotClient iot;
    private final String region;
    private final ModelProperties.Jobs props;

    AwsJobsGateway(IotClient iot, String region, ModelProperties.Jobs props) {
        this.iot = iot;
        this.region = region;
        this.props = props;
    }

    @Override
    public void create(String jobId, List<UUID> nodeIds, String document) {
        if (props.accountId().isBlank() || props.presignRoleArn().isBlank()) {
            throw new IllegalStateException("Faltan la cuenta o el rol de prefirmado de los trabajos.");
        }
        List<String> targets = nodeIds.stream().map(n -> "arn:aws:iot:" + region + ":" + props.accountId() + ":thing/" + n).toList();
        AbortCriteria abort = AbortCriteria.builder().failureType(JobExecutionFailureType.ALL).action(AbortAction.CANCEL)
                .thresholdPercentage(props.abortThreshold() * 100).minNumberOfExecutedThings(props.minExecutedForAbort()).build();
        iot.createJob(r -> r.jobId(jobId).targets(targets).document(document).targetSelection(TargetSelection.SNAPSHOT)
                .presignedUrlConfig(p -> p.roleArn(props.presignRoleArn()).expiresInSec(props.presignTtl().toSeconds()))
                .abortConfig(a -> a.criteriaList(abort))
                .timeoutConfig(t -> t.inProgressTimeoutInMinutes(props.inProgressTimeout().toMinutes())));
    }

    @Override
    public void createPlain(String jobId, UUID nodeId, String document) {
        if (props.accountId().isBlank()) {
            throw new IllegalStateException("Falta la cuenta de los trabajos.");
        }
        String target = "arn:aws:iot:" + region + ":" + props.accountId() + ":thing/" + nodeId;
        iot.createJob(r -> r.jobId(jobId).targets(target).document(document).targetSelection(TargetSelection.SNAPSHOT)
                .timeoutConfig(t -> t.inProgressTimeoutInMinutes(30L)));
    }

    @Override
    public void cancel(String jobId) {
        try {
            iot.cancelJob(r -> r.jobId(jobId).force(true));
        } catch (ResourceNotFoundException e) {
            // El trabajo ya no existe: no queda nada que cancelar.
        }
    }

    @Override
    public void cancelExecution(String jobId, UUID nodeId) {
        try {
            iot.cancelJobExecution(r -> r.jobId(jobId).thingName(nodeId.toString()).force(true));
        } catch (ResourceNotFoundException e) {
            // La ejecución ya no existe: no queda nada que cancelar.
        }
    }

    @Override
    public Optional<Execution> execution(String jobId, UUID nodeId) {
        try {
            var execution = iot.describeJobExecution(r -> r.jobId(jobId).thingName(nodeId.toString())).execution();
            Map<String, String> details = execution.statusDetails() == null ? Map.of() : execution.statusDetails().detailsMap();
            return Optional.of(new Execution(execution.statusAsString(), Optional.ofNullable(details.get("code")),
                    Optional.ofNullable(details.get("detail"))));
        } catch (ResourceNotFoundException e) {
            return Optional.empty();
        }
    }
}
