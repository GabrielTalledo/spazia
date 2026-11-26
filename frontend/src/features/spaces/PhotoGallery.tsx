// Galería del espacio (FE-105, ADR-0013): miniaturas con texto alternativo y subida en dos pasos con etapas visibles.
// Base: la galería de fotos del MVP (feat/panel-moderno) en rejilla; aquí con estados de proceso y sin datos inventados.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ImageOff, ImagePlus, LoaderCircle, Trash2 } from "lucide-react";
import { useState, type FormEvent } from "react";
import { catalogClass } from "../../api/queries";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import {
  deletePhoto,
  listPhotos,
  MAX_PHOTO_BYTES,
  PHOTO_TYPES,
  uploadPhoto,
  WriteError,
  type UploadStage,
} from "./api";

const photosKey = (id: string) => ["catalog", "photos", id] as const;

function errorDeArchivo(f: File | null): string | null {
  if (!f) return t("spaces.photos.err.type");
  if (!(PHOTO_TYPES as readonly string[]).includes(f.type)) return t("spaces.photos.err.type");
  if (f.size > MAX_PHOTO_BYTES) return t("spaces.photos.err.size");
  return null;
}

function Subida({ spaceId }: { spaceId: string }) {
  const qc = useQueryClient();
  const [archivo, setArchivo] = useState<File | null>(null);
  const [alt, setAlt] = useState("");
  const [etapa, setEtapa] = useState<UploadStage | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [hecho, setHecho] = useState(false);
  const subir = useMutation({
    mutationFn: () => uploadPhoto(spaceId, archivo as File, alt.trim(), setEtapa),
    onSuccess: () => {
      setHecho(true);
      setArchivo(null);
      setAlt("");
      void qc.invalidateQueries({ queryKey: photosKey(spaceId) });
    },
    onError: (e) =>
      setError(
        e instanceof WriteError && e.status === 409 ? t("spaces.photos.err.full") : t("spaces.photos.err.failed"),
      ),
    onSettled: () => setEtapa(null),
  });
  const enviar = (e: FormEvent) => {
    e.preventDefault();
    setHecho(false);
    const problema = errorDeArchivo(archivo) ?? (alt.trim() ? null : t("spaces.photos.err.alt"));
    setError(problema);
    if (!problema) subir.mutate();
  };
  return (
    <form
      onSubmit={enviar}
      noValidate
      className="flex flex-col gap-2 rounded-inner border border-dashed border-border-strong p-3"
    >
      <p className="flex items-center gap-1.5 text-sm font-semibold text-fg">
        <ImagePlus size={16} aria-hidden="true" />
        {t("spaces.photos.add")}
      </p>
      <label className="flex flex-col gap-1 text-sm text-fg-2">
        {t("spaces.photos.file")}
        <input
          type="file"
          accept={PHOTO_TYPES.join(",")}
          onChange={(e) => setArchivo(e.target.files?.[0] ?? null)}
          className="text-sm text-fg file:mr-2 file:h-(--control-h) file:rounded-control file:border file:border-border-strong file:bg-surface file:px-2.5 file:text-fg hover:file:bg-hover"
        />
      </label>
      <label className="flex flex-col gap-1 text-sm text-fg-2">
        {t("spaces.photos.alt")}
        <input
          value={alt}
          maxLength={200}
          onChange={(e) => setAlt(e.target.value)}
          aria-describedby="photo-alt-hint"
          className="h-(--control-h) rounded-control border border-border-strong bg-surface px-2.5 text-base text-fg"
        />
        <span id="photo-alt-hint" className="text-xs">
          {t("spaces.photos.altHint")}
        </span>
      </label>
      <div className="flex flex-wrap items-center gap-2">
        <Button type="submit" disabled={subir.isPending}>
          {subir.isPending ? (
            <LoaderCircle size={16} aria-hidden="true" className="animate-spin motion-reduce:animate-none" />
          ) : null}
          {t("spaces.photos.upload")}
        </Button>
        <p role="status" aria-live="polite" className="text-sm text-fg-2">
          {etapa ? t(`spaces.photos.stage.${etapa}`) : hecho ? t("spaces.photos.done") : ""}
        </p>
      </div>
      {error ? (
        <p role="alert" className="text-sm text-critical-fg">
          {error}
        </p>
      ) : null}
    </form>
  );
}

export function PhotoGallery({ spaceId, canEdit }: { spaceId: string; canEdit: boolean }) {
  const qc = useQueryClient();
  const fotos = useQuery({
    queryKey: photosKey(spaceId),
    queryFn: ({ signal }) => listPhotos(spaceId, { signal }),
    ...catalogClass,
  });
  const quitar = useMutation({
    mutationFn: (photoId: string) => deletePhoto(spaceId, photoId),
    onSettled: () => void qc.invalidateQueries({ queryKey: photosKey(spaceId) }),
  });
  const lista = [...(fotos.data ?? [])].sort((a, b) => a.position - b.position);
  return (
    <div className="flex flex-col gap-3">
      {fotos.isPending ? (
        <Skeleton className="h-24" />
      ) : fotos.isError ? (
        <p className="text-sm text-fg-2">{t("map.sectionError")}</p>
      ) : lista.length === 0 ? (
        <p className="text-sm text-fg-2">{t("spaces.photos.empty")}</p>
      ) : (
        <ul className="grid grid-cols-[repeat(auto-fill,minmax(7.5rem,1fr))] gap-2">
          {lista.map((f) => (
            <li
              key={f.space_photo_id}
              className="group relative aspect-[4/3] overflow-hidden rounded-inner border border-border bg-bg"
            >
              {f.status === "ready" && f.thumb_url ? (
                <a
                  href={f.medium_url ?? f.thumb_url}
                  target="_blank"
                  rel="noopener noreferrer"
                  aria-label={t("spaces.photos.open", { alt: f.alt_text })}
                >
                  <img
                    src={f.thumb_url}
                    alt={f.alt_text}
                    loading="lazy"
                    className="size-full object-cover transition-transform duration-(--dur-base) ease-spazia group-hover:scale-105 motion-reduce:transition-none"
                  />
                </a>
              ) : (
                <div className="grid size-full place-items-center gap-1 p-2 text-center text-xs text-fg-2">
                  {f.status === "failed" ? (
                    <ImageOff size={18} aria-hidden="true" />
                  ) : (
                    <LoaderCircle size={18} aria-hidden="true" className="animate-spin motion-reduce:animate-none" />
                  )}
                  {f.status === "failed" ? t("spaces.photos.failed") : t("spaces.photos.processing")}
                </div>
              )}
              {canEdit ? (
                <Button
                  variant="outline"
                  size="icon"
                  aria-label={t("spaces.photos.delete", { alt: f.alt_text })}
                  onClick={() => quitar.mutate(f.space_photo_id)}
                  className="absolute top-1 right-1 bg-surface opacity-90 hover:opacity-100 focus-visible:opacity-100"
                >
                  <Trash2 size={14} aria-hidden="true" />
                </Button>
              ) : null}
            </li>
          ))}
        </ul>
      )}
      {canEdit ? <Subida spaceId={spaceId} /> : null}
    </div>
  );
}
