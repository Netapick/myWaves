import { useEffect } from 'react'
import { useNavigate } from 'react-router-dom'
import { Capacitor, registerPlugin, type PluginListenerHandle } from '@capacitor/core'
import { useFavoriteSpots } from '../hooks/useFavoriteSpots'
import { SEED_SPOTS, type Spot } from '../domain/spot'

interface WidgetBridgePlugin {
  setSpots(options: { spots: Spot[] }): Promise<void>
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
  const android = Capacitor.getPlatform() === 'android'

  useEffect(() => {
    if (!android || !favorites) return
    const byId = new Map<string, Spot>()
    for (const spot of [...SEED_SPOTS, ...favorites]) byId.set(spot.id, { ...byId.get(spot.id), ...spot })
    WidgetBridge.setSpots({ spots: [...byId.values()] }).catch((e: unknown) => console.warn('widget', e))
  }, [android, favorites])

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
