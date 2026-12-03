import { startFastest } from './fastest.ts'
import { startProof } from './proof.ts'

// Listen before the proof announces its first level.
startFastest()
startProof()
