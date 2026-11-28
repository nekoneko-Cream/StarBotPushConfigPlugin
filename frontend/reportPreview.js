export function createReportPreviewScheduler ({ render, onResult, onError = () => {}, delay = 150, setTimer = setTimeout, clearTimer = clearTimeout } = {}) {
  let timer = null
  let generation = 0
  let active = null
  const cancel = () => {
    generation++
    if (timer != null) { clearTimer(timer); timer = null }
    if (active) { active.abort(); active = null }
  }
  return {
    cancel,
    schedule (modules, immediate = false) {
      cancel()
      const ticket = generation
      let snapshot
      try { snapshot = JSON.parse(JSON.stringify(modules)) } catch (err) { onError(err); return }
      const run = () => {
        timer = null
        const controller = new AbortController()
        active = controller
        let result
        try { result = render(snapshot, controller.signal) } catch (err) { if (ticket === generation) onError(err); return }
        Promise.resolve(result)
          .then(value => { if (ticket === generation && !controller.signal.aborted) onResult(value) })
          .catch(err => { if (ticket === generation && !controller.signal.aborted) onError(err) })
      }
      if (immediate) run()
      else timer = setTimer(run, delay)
    }
  }
}
