import { createHash, randomBytes } from "node:crypto"
import { and, desc, eq, gt, isNull, lt, or, sql } from "drizzle-orm"
import type { Database } from "./db/index.js"
import { inviteCodes } from "./db/schema.js"

const CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

export function normalizeInviteCode(raw: string): string {
  return raw.trim().toUpperCase().replace(/[^A-Z0-9]/g, "")
}

export function hashInviteCode(raw: string): string {
  return createHash("sha256").update(normalizeInviteCode(raw)).digest("hex")
}

function generateReadableInviteCode(): string {
  const bytes = randomBytes(8)
  let part1 = ""
  let part2 = ""
  for (let i = 0; i < 4; i++) {
    part1 += CODE_ALPHABET[bytes[i]! % CODE_ALPHABET.length]
    part2 += CODE_ALPHABET[bytes[i + 4]! % CODE_ALPHABET.length]
  }
  return `SANSAR-${part1}-${part2}`
}

export async function createInviteCode(
  db: Database,
  createdByUserId: string,
  options: { label?: string; maxUses?: number; expiresInHours?: number },
) {
  const code = generateReadableInviteCode()
  const maxUses = Math.max(1, Math.min(options.maxUses ?? 1, 100))
  const expiresAt = options.expiresInHours
    ? new Date(Date.now() + options.expiresInHours * 3600_000)
    : null
  const [row] = await db
    .insert(inviteCodes)
    .values({
      codeHash: hashInviteCode(code),
      label: options.label?.trim() || null,
      createdByUserId,
      maxUses,
      expiresAt,
    })
    .returning()
  return {
    id: row!.id,
    code,
    label: row!.label,
    maxUses: row!.maxUses,
    usedCount: row!.usedCount,
    expiresAt: row!.expiresAt,
    createdAt: row!.createdAt,
  }
}

export async function listInviteCodes(db: Database) {
  return db
    .select({
      id: inviteCodes.id,
      label: inviteCodes.label,
      maxUses: inviteCodes.maxUses,
      usedCount: inviteCodes.usedCount,
      expiresAt: inviteCodes.expiresAt,
      revokedAt: inviteCodes.revokedAt,
      createdAt: inviteCodes.createdAt,
    })
    .from(inviteCodes)
    .orderBy(desc(inviteCodes.createdAt))
}

export async function revokeInviteCode(db: Database, id: string) {
  const [updated] = await db
    .update(inviteCodes)
    .set({ revokedAt: new Date() })
    .where(and(eq(inviteCodes.id, id), isNull(inviteCodes.revokedAt)))
    .returning({ id: inviteCodes.id })
  return Boolean(updated)
}

export async function verifyInviteCode(db: Database, rawCode: string): Promise<string | null> {
  if (!db.select) return null
  const normalized = normalizeInviteCode(rawCode)
  if (normalized.length < 6) return null
  const now = new Date()
  const [row] = await db
    .select({ id: inviteCodes.id })
    .from(inviteCodes)
    .where(
      and(
        eq(inviteCodes.codeHash, hashInviteCode(normalized)),
        isNull(inviteCodes.revokedAt),
        lt(inviteCodes.usedCount, inviteCodes.maxUses),
        or(isNull(inviteCodes.expiresAt), gt(inviteCodes.expiresAt, now)),
      ),
    )
    .limit(1)
  return row?.id ?? null
}

export async function consumeInviteCodeById(db: Database, id: string): Promise<boolean> {
  if (!db.update) return false
  const [updated] = await db
    .update(inviteCodes)
    .set({ usedCount: sql`${inviteCodes.usedCount} + 1` })
    .where(
      and(
        eq(inviteCodes.id, id),
        isNull(inviteCodes.revokedAt),
        lt(inviteCodes.usedCount, inviteCodes.maxUses),
      ),
    )
    .returning({ id: inviteCodes.id })
  return Boolean(updated)
}
