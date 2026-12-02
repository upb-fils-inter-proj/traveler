import { icon, latLng, type LeafletEventHandlerFnMap, type Marker as LeafletMarker } from 'leaflet'
import markerIcon2xUrl from 'leaflet/dist/images/marker-icon-2x.png'
import markerIconUrl from 'leaflet/dist/images/marker-icon.png'
import markerShadowUrl from 'leaflet/dist/images/marker-shadow.png'
import 'leaflet/dist/leaflet.css'
import { useEffect, useMemo } from 'react'
import { Circle, MapContainer, Marker, TileLayer, useMap, useMapEvents } from 'react-leaflet'
import type { LatLon } from '../api/attractions.ts'

/** Sinaia, where the map starts when there is no pin yet. */
const DEFAULT_CENTER: [number, number] = [45.35, 25.55]
const DEFAULT_ZOOM = 13
const PIN_ZOOM = 15

const OSM_TILES = 'https://tile.openstreetmap.org/{z}/{x}/{y}.png'
const OSM_ATTRIBUTION =
  '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'

// Leaflet looks for its marker images next to its CSS, which a bundler moves.
const pinIcon = icon({
  iconUrl: markerIconUrl,
  iconRetinaUrl: markerIcon2xUrl,
  shadowUrl: markerShadowUrl,
  iconSize: [25, 41],
  iconAnchor: [12, 41],
  shadowSize: [41, 41],
})

export interface LocationMapProps {
  position: LatLon | null
  onChange: (position: LatLon) => void
  disabled?: boolean
  /** Draws a red circle of this radius (meters) around the pin: the danger area. */
  dangerRadiusM?: number | null
  /** CSS class of the map, to size it. */
  className?: string
}

const DANGER_STYLE = { color: '#b3261e', fillColor: '#b3261e', fillOpacity: 0.2, weight: 2 }

function ClickToPlace({ onChange }: Pick<LocationMapProps, 'onChange'>) {
  useMapEvents({
    click(event) {
      const { lat, lng } = event.latlng.wrap()
      onChange({ lat, lon: lng })
    },
  })
  return null
}

/** Brings a pin typed into the coordinate fields into view. */
function KeepInView({ position }: { position: LatLon }) {
  const map = useMap()
  useEffect(() => {
    const target: [number, number] = [position.lat, position.lon]
    if (!map.getBounds().contains(target)) map.panTo(target)
  }, [map, position.lat, position.lon])
  return null
}

/** Zooms out until the whole danger circle is visible. */
function FitDanger({ position, radiusM }: { position: LatLon; radiusM: number }) {
  const map = useMap()
  useEffect(() => {
    map.fitBounds(latLng(position.lat, position.lon).toBounds(radiusM * 2.4))
  }, [map, position.lat, position.lon, radiusM])
  return null
}

/** OpenStreetMap map to place the attraction's pin, by clicking or dragging. */
export default function LocationMap({
  position,
  onChange,
  disabled = false,
  dangerRadiusM = null,
  className = 'location-map',
}: LocationMapProps) {
  const eventHandlers = useMemo<LeafletEventHandlerFnMap>(
    () => ({
      dragend(event) {
        const { lat, lng } = (event.target as LeafletMarker).getLatLng().wrap()
        onChange({ lat, lon: lng })
      },
    }),
    [onChange],
  )

  return (
    <MapContainer
      className={className}
      center={position ? [position.lat, position.lon] : DEFAULT_CENTER}
      zoom={position ? PIN_ZOOM : DEFAULT_ZOOM}
      scrollWheelZoom={false}
    >
      <TileLayer url={OSM_TILES} attribution={OSM_ATTRIBUTION} maxZoom={19} />
      {!disabled && <ClickToPlace onChange={onChange} />}
      {position && (
        <>
          <Marker
            position={[position.lat, position.lon]}
            icon={pinIcon}
            draggable={!disabled}
            eventHandlers={eventHandlers}
          />
          {dangerRadiusM === null ? (
            <KeepInView position={position} />
          ) : (
            <>
              <Circle
                center={[position.lat, position.lon]}
                radius={dangerRadiusM}
                pathOptions={DANGER_STYLE}
              />
              <FitDanger position={position} radiusM={dangerRadiusM} />
            </>
          )}
        </>
      )}
    </MapContainer>
  )
}
