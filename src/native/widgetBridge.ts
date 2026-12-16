import { useEffect } from 'react'
import { useNavigate } from 'react-router-dom'
import { Capacitor, registerPlugin, type PluginListenerHandle } from '@capacitor/core'
import { useFavoriteSpots } from '../hooks/useFavoriteSpots'
import { useSettings } from '../hooks/useSettings'
import { SEED_SPOTS, type Spot } from '../domain/spot'
import { findNearestMarcTable, predictMarcTideHeightSeries } from '../domain/marcCurrent'
import { MARC_CURRENT_ATLAS } from '../domain/marcCurrentAtlas.generated'
import { extractTideEvents } from '../domain/tideEvents'

/** Spot envoyé au widget, avec les PM/BM de l'app : [instant ms, hauteur / niveau moyen, 1 = PM]. */
type WidgetSpot = Spot & { appTide?: [number, number, number][] }

/** Même source que la fiche du spot : atlas MARC, sauf pour les spots ancrés sur un marégraphe. */
function withAppTide(spot: Spot): WidgetSpot {
  if (spot.shomStationId) return spot
  const elevation = findNearestMarcTable(MARC_CURRENT_ATLAS, spot.latitude, spot.longitude)?.table.elevation
  if (!elevation) return spot
  const day = 86_400_000
  const series = predictMarcTideHeightSeries(elevation, new Date(Date.now() - 2 * day), new Date(Date.now() + 30 * day))
  const appTide = extractTideEvents(series).map(
    (e): [number, number, number] => [e.time.getTime(), Math.round(e.height * 100) / 100, e.phase === 'high' ? 1 : 0],
  )
  return { ...spot, appTide }
}

interface WidgetBridgePlugin {
  setSpots(options: { spots: WidgetSpot[]; sillHeightM: number; sillAlertClearanceM: number }): Promise<void>
  addListener(
    event: 'openSpot',
    listener: (data: { spotId: string }) => void,
  ): Promise<PluginListenerHandle>
}

const WidgetBridge = registerPlugin<WidgetBridgePlugin>('WidgetBridge')

/**
 * Relie l'app au widget Android « Marée et vagues » : lui transmet la liste des spots
 * (les favoris vivent dans IndexedDB, inaccessible au code natif) et ouvre la fiche du
 * spot quand on touche le widget. Sans effet hors Android.
 */
export function useWidgetBridge(): void {
  const navigate = useNavigate()
  const favorites = useFavoriteSpots()
  const { settings, loaded } = useSettings()
  const sillHeightM = settings.sillHeightM
  const sillAlertClearanceM = settings.sillAlertClearanceM
  const android = Capacitor.getPlatform() === 'android'

  useEffect(() => {
    if (!android || !favorites || !loaded) return
    const byId = new Map<string, Spot>()
    for (const spot of [...SEED_SPOTS, ...favorites]) byId.set(spot.id, { ...byId.get(spot.id), ...spot })
    WidgetBridge.setSpots({ spots: [...byId.values()].map(withAppTide), sillHeightM, sillAlertClearanceM }).catch((e: unknown) => console.warn('widget', e))
  }, [android, favorites, loaded, sillHeightM, sillAlertClearanceM])

  useEffect(() => {
    if (!android) return
    const handle = WidgetBridge.addListener('openSpot', ({ spotId }) => {
      navigate(`/spots/${encodeURIComponent(spotId)}`)
    })
    return () => {
      void handle.then((h) => h.remove())
    }
  }, [android, navigate])
}
