import type { PipelineNative } from '../native';

/** Records every PipelineNative call as [name, ...args]. */
export class FakeNative implements PipelineNative {
  calls: unknown[][] = [];
  constructor(private stored: string | null = null) {}

  startClip(pre: boolean) {
    this.calls.push(['startClip', pre]);
  }
  finishClip(keep: boolean, reason: string) {
    this.calls.push(['finishClip', keep, reason]);
  }
  reportEnginePhase(phase: string, t: number) {
    this.calls.push(['reportEnginePhase', phase, t]);
  }
  getSettingsJson() {
    return this.stored;
  }
  applySettingsJson(json: string) {
    this.calls.push(['applySettingsJson', json]);
  }
  resolveSettingsRequest(id: string, json: string) {
    this.calls.push(['resolveSettingsRequest', id, json]);
  }
  addListener() {
    return { remove() {} };
  }

  callsOf(name: string) {
    return this.calls.filter((c) => c[0] === name);
  }
  clipCalls() {
    return this.calls.filter((c) => c[0] === 'startClip' || c[0] === 'finishClip');
  }
  phases() {
    return this.callsOf('reportEnginePhase').map((c) => c[1]);
  }
}
