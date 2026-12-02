/** argon2id via Bun.password. Passwords are never logged or stored in plain text. */

export type HashCost = { memoryCost: number; timeCost: number }

export type Passwords = {
  hash(password: string): Promise<string>
  /**
   * Verify against `hash`, or against a dummy hash when the account does not exist, so a
   * missing username costs the same time as a wrong password.
   */
  verify(password: string, hash: string | null): Promise<boolean>
}

/** `cost` lowers the work factor for tests; production uses Bun's argon2id defaults. */
export function createPasswords(cost?: HashCost): Passwords {
  const options = { algorithm: 'argon2id' as const, ...cost }
  let dummy: Promise<string> | null = null

  const hash = (password: string) => Bun.password.hash(password, options)

  return {
    hash,
    async verify(password, stored) {
      if (stored) return Bun.password.verify(password, stored)
      dummy ??= hash('quod-dummy-password-for-timing')
      await Bun.password.verify(password, await dummy)
      return false
    },
  }
}
