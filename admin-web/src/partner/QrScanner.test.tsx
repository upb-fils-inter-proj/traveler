import { act, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import QrScanner from './QrScanner.tsx'

function fakeStream() {
  const track = { stop: vi.fn() }
  return { track, stream: { getTracks: () => [track] } as unknown as MediaStream }
}

function setCamera(getUserMedia: unknown) {
  Object.defineProperty(navigator, 'mediaDevices', { value: { getUserMedia }, configurable: true })
}

describe('QrScanner', () => {
  beforeEach(() => {
    vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined)
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
    Reflect.deleteProperty(navigator, 'mediaDevices')
  })

  it('asks for the rear camera, reads a code with the native detector and stops the camera on leaving', async () => {
    const { stream, track } = fakeStream()
    const getUserMedia = vi.fn().mockResolvedValue(stream)
    setCamera(getUserMedia)
    vi.stubGlobal(
      'BarcodeDetector',
      class {
        detect = async () => [{ rawValue: 'TRVV1.abc' }]
      },
    )
    const onDecode = vi.fn()
    const onReady = vi.fn()
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    const { unmount } = render(
      <QrScanner onDecode={onDecode} onProblem={vi.fn()} onReady={onReady} paused={false} label="Camera view" />,
    )
    await act(async () => {})

    expect(screen.getByLabelText('Camera view')).toBeInTheDocument()
    expect(getUserMedia).toHaveBeenCalledWith({ video: { facingMode: { ideal: 'environment' } }, audio: false })
    expect(onReady).toHaveBeenCalled()
    await act(async () => vi.advanceTimersByTime(300))
    expect(onDecode).toHaveBeenCalledWith('TRVV1.abc')

    unmount()
    expect(track.stop).toHaveBeenCalled()
  })

  it('does not look for codes while paused', async () => {
    const { stream } = fakeStream()
    setCamera(vi.fn().mockResolvedValue(stream))
    const detect = vi.fn(async () => [{ rawValue: 'TRVV1.abc' }])
    vi.stubGlobal('BarcodeDetector', class { detect = detect })
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] })
    render(<QrScanner onDecode={vi.fn()} onProblem={vi.fn()} paused label="Camera view" />)
    await act(async () => {})
    await act(async () => vi.advanceTimersByTime(1000))

    expect(detect).not.toHaveBeenCalled()
  })

  it('stops a camera that arrives after the page was left', async () => {
    const { stream, track } = fakeStream()
    let arrive: (value: MediaStream) => void = () => {}
    setCamera(vi.fn(() => new Promise<MediaStream>((resolve) => (arrive = resolve))))
    const { unmount } = render(<QrScanner onDecode={vi.fn()} onProblem={vi.fn()} paused={false} label="Camera view" />)
    unmount()
    await act(async () => arrive(stream))

    expect(track.stop).toHaveBeenCalled()
  })

  it.each([
    ['NotAllowedError', 'denied'],
    ['NotFoundError', 'notFound'],
    ['AbortError', 'error'],
  ])('reports %s as %s', async (name, problem) => {
    setCamera(vi.fn().mockRejectedValue(new DOMException('no', name)))
    const onProblem = vi.fn()
    render(<QrScanner onDecode={vi.fn()} onProblem={onProblem} paused={false} label="Camera view" />)
    await act(async () => {})

    expect(onProblem).toHaveBeenCalledWith(problem)
  })

  it('reports a browser without camera support', async () => {
    const onProblem = vi.fn()
    render(<QrScanner onDecode={vi.fn()} onProblem={onProblem} paused={false} label="Camera view" />)
    await act(async () => {})

    expect(onProblem).toHaveBeenCalledWith('unsupported')
  })
})
