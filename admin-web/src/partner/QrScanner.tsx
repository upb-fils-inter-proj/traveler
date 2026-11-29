import { useEffect, useRef } from 'react'

/** Why the camera cannot be used. */
export type CameraProblem = 'denied' | 'unsupported' | 'notFound' | 'error'

export interface QrScannerProps {
  /** Called with the text of every QR code seen, while not paused. */
  onDecode: (text: string) => void
  /** Called once when the camera cannot be started. */
  onProblem: (problem: CameraProblem) => void
  /** Called once the camera image is running. */
  onReady?: () => void
  /** Keeps the camera on but stops looking for codes. */
  paused: boolean
  /** The accessible name of the camera view. */
  label: string
}

/** The part of the native Barcode Detection API that is used here. */
interface NativeDetector {
  detect(source: HTMLVideoElement): Promise<{ rawValue: string }[]>
}
type NativeDetectorConstructor = new (options: { formats: string[] }) => NativeDetector

const SCAN_INTERVAL_MS = 250
const MAX_FRAME_WIDTH = 640

function problemOf(error: unknown): CameraProblem {
  const name = error instanceof DOMException ? error.name : ''
  if (name === 'NotAllowedError' || name === 'SecurityError') return 'denied'
  if (name === 'NotFoundError' || name === 'OverconstrainedError') return 'notFound'
  return 'error'
}

type Decoder = (video: HTMLVideoElement) => Promise<string | null>

/** The native BarcodeDetector where the browser has it, jsQR (loaded on demand) otherwise. */
function createDecoder(): Decoder {
  const Native = (window as unknown as { BarcodeDetector?: NativeDetectorConstructor }).BarcodeDetector
  if (Native) {
    const detector = new Native({ formats: ['qr_code'] })
    return async (video) => (await detector.detect(video))[0]?.rawValue ?? null
  }
  const canvas = document.createElement('canvas')
  return async (video) => {
    if (video.videoWidth === 0) return null
    const scale = Math.min(1, MAX_FRAME_WIDTH / video.videoWidth)
    canvas.width = Math.round(video.videoWidth * scale)
    canvas.height = Math.round(video.videoHeight * scale)
    const context = canvas.getContext('2d', { willReadFrequently: true })
    if (!context) return null
    context.drawImage(video, 0, 0, canvas.width, canvas.height)
    const image = context.getImageData(0, 0, canvas.width, canvas.height)
    const { default: jsQR } = await import('jsqr')
    return jsQR(image.data, image.width, image.height, { inversionAttempts: 'dontInvert' })?.data ?? null
  }
}

/**
 * The camera view. It asks for the rear camera, reads QR codes from it and
 * stops every camera track when it is removed from the page.
 */
export default function QrScanner({ onDecode, onProblem, onReady, paused, label }: QrScannerProps) {
  const videoRef = useRef<HTMLVideoElement>(null)
  const pausedRef = useRef(paused)
  const callbacks = useRef({ onDecode, onProblem, onReady })

  useEffect(() => {
    pausedRef.current = paused
    callbacks.current = { onDecode, onProblem, onReady }
  })

  useEffect(() => {
    let stopped = false
    let stream: MediaStream | null = null
    let timer: ReturnType<typeof setInterval> | undefined

    async function start() {
      if (!navigator.mediaDevices?.getUserMedia) {
        callbacks.current.onProblem('unsupported')
        return
      }
      try {
        stream = await navigator.mediaDevices.getUserMedia({
          video: { facingMode: { ideal: 'environment' } },
          audio: false,
        })
      } catch (error) {
        if (!stopped) callbacks.current.onProblem(problemOf(error))
        return
      }
      if (stopped) {
        stream.getTracks().forEach((track) => track.stop())
        return
      }
      const video = videoRef.current
      if (!video) return
      video.srcObject = stream
      try {
        await video.play()
      } catch {
        // A blocked autoplay still leaves the stream attached; detection can go on.
      }
      callbacks.current.onReady?.()

      const decode = createDecoder()
      let busy = false
      timer = setInterval(() => {
        if (busy || pausedRef.current) return
        busy = true
        decode(video)
          .then((text) => {
            if (text && !stopped && !pausedRef.current) callbacks.current.onDecode(text)
          })
          .catch(() => {
            // One bad frame is not worth reporting; the next one may decode.
          })
          .finally(() => {
            busy = false
          })
      }, SCAN_INTERVAL_MS)
    }

    void start()
    const video = videoRef.current
    return () => {
      stopped = true
      if (timer !== undefined) clearInterval(timer)
      stream?.getTracks().forEach((track) => track.stop())
      if (video) video.srcObject = null
    }
  }, [])

  return (
    <video
      ref={videoRef}
      className="scan-video"
      aria-label={label}
      muted
      playsInline
      autoPlay
    />
  )
}
