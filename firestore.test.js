const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_honor_x7c";
const BOB_UID = "bob_oppo_a16";
const EVE_UID = "eve_intruder";
const WORLD_ID = "world_main_001";
const INVITE_CODE = "TERR2026";
const HASH_A = "a".repeat(64);
const HASH_B = "b".repeat(64);

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msAgo = 5000) {
  return new Date(Date.now() - msAgo);
}

function futureDate(msAhead = 90000) {
  return new Date(Date.now() + msAhead);
}

function makeWorldPayload(ownerUid, memberUids = [ownerUid]) {
  const now = pastDate(2000);
  return {
    name: "Calamity Co-op",
    inviteCode: INVITE_CODE,
    terrariaVersion: "1.4.6",
    worldSize: "SMALL",
    ownerUid,
    memberUids,
    activeVersionNumber: 0,
    retentionLimit: 5,
    idleTimeoutSeconds: 180,
    createdAt: now,
    updatedAt: now,
  };
}

function makeUnlockedLock(memberUids) {
  return {
    status: "UNLOCKED",
    hostUid: "",
    hostName: "",
    hostDevice: "",
    leaseId: "",
    fencingToken: 0,
    endpointHost: "",
    endpointPort: 7777,
    transportType: "NONE",
    connectedPlayerUids: [],
    memberUids,
    updatedAt: pastDate(1000),
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("worlds").where("memberUids", "array-contains", ALICE_UID).get());
  await assertFails(unauth.collection("invites").doc(INVITE_CODE).get());
  await assertFails(unauth.collection("worlds").doc(WORLD_ID).set(makeWorldPayload(ALICE_UID)));
});

test("Owner creates world + invite; invite lookup works via get only (no list)", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(alice.collection("worlds").doc(WORLD_ID).set(makeWorldPayload(ALICE_UID)));
  await assertSucceeds(
    alice.collection("invites").doc(INVITE_CODE).set({
      inviteCode: INVITE_CODE,
      worldId: WORLD_ID,
      worldName: "Calamity Co-op",
      ownerUid: ALICE_UID,
      createdAt: pastDate(1000),
    })
  );

  // Bob can look up exact invite code, cannot list invites
  await assertSucceeds(bob.collection("invites").doc(INVITE_CODE).get());
  await assertFails(bob.collection("invites").get());

  // Unfiltered worlds list fails; filtered list succeeds for Alice only
  await assertFails(alice.collection("worlds").get());
  await assertSucceeds(alice.collection("worlds").where("memberUids", "array-contains", ALICE_UID).get());
  await assertFails(bob.collection("worlds").doc(WORLD_ID).get());
});

test("Bob joins via invite code; Eve cannot read world or steal ownership", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const eve = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(alice.collection("worlds").doc(WORLD_ID).set(makeWorldPayload(ALICE_UID)));
  await assertSucceeds(
    alice.collection("invites").doc(INVITE_CODE).set({
      inviteCode: INVITE_CODE,
      worldId: WORLD_ID,
      worldName: "Calamity Co-op",
      ownerUid: ALICE_UID,
      createdAt: pastDate(1000),
    })
  );

  // Bob appends himself via invite join branch
  await assertSucceeds(
    bob.collection("worlds").doc(WORLD_ID).update({
      memberUids: [ALICE_UID, BOB_UID],
      updatedAt: pastDate(500),
    })
  );

  // Bob cannot hijack ownerUid or add ghost field
  await assertFails(
    bob.collection("worlds").doc(WORLD_ID).update({
      ownerUid: BOB_UID,
      updatedAt: pastDate(200),
    })
  );
  await assertFails(
    bob.collection("worlds").doc(WORLD_ID).update({
      isAdmin: true,
      updatedAt: pastDate(200),
    })
  );

  // Eve cannot read the world or join with someone else's UID
  await assertFails(eve.collection("worlds").doc(WORLD_ID).get());
  await assertFails(
    eve.collection("worlds").doc(WORLD_ID).update({
      memberUids: [ALICE_UID, BOB_UID, "fake_uid"],
      updatedAt: pastDate(200),
    })
  );
});

test("Distributed host lock prevents simultaneous hosts and enforces fencing tokens", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(alice.collection("worlds").doc(WORLD_ID).set(makeWorldPayload(ALICE_UID, [ALICE_UID, BOB_UID])));
  const lockRefA = alice.collection("worlds").doc(WORLD_ID).collection("session").doc("lock");
  const lockRefB = bob.collection("worlds").doc(WORLD_ID).collection("session").doc("lock");

  // Member reading non-existent lock doc during creation race must succeed (not PERMISSION_DENIED)
  await assertSucceeds(lockRefA.get());
  await assertFails(testEnv.authenticatedContext(EVE_UID).firestore().collection("worlds").doc(WORLD_ID).collection("session").doc("lock").get());

  await assertSucceeds(lockRefA.set(makeUnlockedLock([ALICE_UID, BOB_UID])));

  // Alice acquires lock (fencingToken 0 -> 1)
  await assertSucceeds(
    lockRefA.update({
      status: "LOCKED",
      hostUid: ALICE_UID,
      hostName: "Alice",
      hostDevice: "HONOR X7c 5G",
      leaseId: "lease_alice_001",
      fencingToken: 1,
      endpointHost: "192.168.1.42",
      endpointPort: 7777,
      transportType: "LAN",
      connectedPlayerUids: [ALICE_UID],
      acquiredAt: pastDate(500),
      heartbeatAt: pastDate(500),
      expiresAt: futureDate(90000),
      updatedAt: pastDate(500),
    })
  );

  // Bob CANNOT steal active lock!
  await assertFails(
    lockRefB.update({
      status: "LOCKED",
      hostUid: BOB_UID,
      hostName: "Bob",
      hostDevice: "OPPO A16",
      leaseId: "lease_bob_001",
      fencingToken: 2,
      endpointHost: "192.168.1.43",
      endpointPort: 7777,
      transportType: "LAN",
      connectedPlayerUids: [BOB_UID],
      acquiredAt: pastDate(200),
      heartbeatAt: pastDate(200),
      expiresAt: futureDate(90000),
      updatedAt: pastDate(200),
    })
  );

  // Bob CANNOT release Alice's non-expired lock
  await assertFails(
    lockRefB.update({
      status: "UNLOCKED",
      hostUid: "",
      hostName: "",
      hostDevice: "",
      leaseId: "",
      endpointHost: "",
      endpointPort: 7777,
      transportType: "NONE",
      connectedPlayerUids: [],
      updatedAt: pastDate(200),
    })
  );

  // Alice renews heartbeat cleanly
  await assertSucceeds(
    lockRefA.update({
      heartbeatAt: pastDate(100),
      expiresAt: futureDate(95000),
      connectedPlayerUids: [ALICE_UID, BOB_UID],
      updatedAt: pastDate(100),
    })
  );

  // Alice cleanly releases lock
  await assertSucceeds(
    lockRefA.update({
      status: "UNLOCKED",
      hostUid: "",
      hostName: "",
      hostDevice: "",
      leaseId: "",
      endpointHost: "",
      endpointPort: 7777,
      transportType: "NONE",
      connectedPlayerUids: [],
      updatedAt: pastDate(50),
    })
  );

  // Now Bob acquires lock on OPPO A16 (fencingToken 1 -> 2)
  await assertSucceeds(
    lockRefB.update({
      status: "LOCKED",
      hostUid: BOB_UID,
      hostName: "Bob",
      hostDevice: "OPPO A16",
      leaseId: "lease_bob_002",
      fencingToken: 2,
      endpointHost: "192.168.1.43",
      endpointPort: 7777,
      transportType: "LAN",
      connectedPlayerUids: [BOB_UID],
      acquiredAt: pastDate(100),
      heartbeatAt: pastDate(100),
      expiresAt: futureDate(90000),
      updatedAt: pastDate(100),
    })
  );
});

test("Expired host lease can be safely released by partner", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(alice.collection("worlds").doc(WORLD_ID).set(makeWorldPayload(ALICE_UID, [ALICE_UID, BOB_UID])));
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("worlds").doc(WORLD_ID).collection("session").doc("lock").set({
      status: "LOCKED",
      hostUid: ALICE_UID,
      hostName: "Alice",
      hostDevice: "HONOR X7c 5G",
      leaseId: "lease_stale_001",
      fencingToken: 3,
      endpointHost: "100.64.0.10",
      endpointPort: 7777,
      transportType: "MESH_VPN",
      connectedPlayerUids: [ALICE_UID],
      memberUids: [ALICE_UID, BOB_UID],
      acquiredAt: pastDate(200000),
      heartbeatAt: pastDate(150000),
      expiresAt: pastDate(60000), // Expired 60s ago
      updatedAt: pastDate(150000),
    });
  });

  // Bob can take over the expired lease (fencingToken 3 -> 4)
  await assertSucceeds(
    bob.collection("worlds").doc(WORLD_ID).collection("session").doc("lock").update({
      status: "LOCKED",
      hostUid: BOB_UID,
      hostName: "Bob",
      hostDevice: "OPPO A16",
      leaseId: "lease_recovery_001",
      fencingToken: 4,
      endpointHost: "192.168.1.43",
      endpointPort: 7777,
      transportType: "LAN",
      connectedPlayerUids: [BOB_UID],
      acquiredAt: pastDate(500),
      heartbeatAt: pastDate(500),
      expiresAt: futureDate(90000),
      updatedAt: pastDate(500),
    })
  );
});

test("Version manifest and chunk uploads enforce hashes, immutability, and terminal states", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(alice.collection("worlds").doc(WORLD_ID).set(makeWorldPayload(ALICE_UID, [ALICE_UID, BOB_UID])));
  const verRef = alice.collection("worlds").doc(WORLD_ID).collection("versions").doc("v1_abc");

  await assertSucceeds(
    verRef.set({
      versionNumber: 1,
      status: "UPLOADING",
      rawSizeBytes: 102400,
      compressedSizeBytes: 40960,
      chunkCount: 1,
      chunkSizeBytes: 512000,
      rawSha256: HASH_A,
      compressedSha256: HASH_B,
      uploadedByUid: ALICE_UID,
      uploadedByDevice: "HONOR X7c 5G",
      parentVersionId: "",
      fencingToken: 1,
      notes: "Initial world import",
      memberUids: [ALICE_UID, BOB_UID],
      createdAt: pastDate(1000),
    })
  );

  // Upload valid chunk
  const chunkRef = verRef.collection("chunks").doc("0");
  await assertSucceeds(
    chunkRef.set({
      chunkIndex: 0,
      payload: "H4sIAAAAAAAAA+3BMQEAAADCoPVPbQ0PoAAAAACAPwG4A2t2AAEAAA==",
      byteLength: 42,
      chunkSha256: HASH_A,
      uploadedByUid: ALICE_UID,
      memberUids: [ALICE_UID, BOB_UID],
      uploadedAt: pastDate(500),
    })
  );

  // Invalid chunk hash rejected
  await assertFails(
    verRef.collection("chunks").doc("1").set({
      chunkIndex: 1,
      payload: "AAAA",
      byteLength: 3,
      chunkSha256: "not-a-sha256",
      uploadedByUid: ALICE_UID,
      memberUids: [ALICE_UID, BOB_UID],
      uploadedAt: pastDate(500),
    })
  );

  // Bob cannot commit Alice's uploading version
  await assertFails(
    bob.collection("worlds").doc(WORLD_ID).collection("versions").doc("v1_abc").update({
      status: "COMMITTED",
      committedAt: pastDate(100),
    })
  );

  // Alice commits version & updates world pointer
  await assertSucceeds(verRef.update({ status: "COMMITTED", committedAt: pastDate(100) }));
  await assertSucceeds(
    alice.collection("worlds").doc(WORLD_ID).update({
      activeVersionId: "v1_abc",
      activeVersionNumber: 1,
      activeRawSizeBytes: 102400,
      activeCompressedSizeBytes: 40960,
      activeRawSha256: HASH_A,
      lastSavedByDevice: "HONOR X7c 5G",
      lastSavedAt: pastDate(100),
      updatedAt: pastDate(100),
    })
  );

  // Committed version cannot revert to UPLOADING or mutate hash
  await assertFails(verRef.update({ status: "UPLOADING" }));
  await assertFails(verRef.update({ rawSha256: HASH_B }));

  // Bob can query committed versions using aligned memberUids filter
  await assertSucceeds(
    bob.collection("worlds").doc(WORLD_ID).collection("versions")
      .where("memberUids", "array-contains", BOB_UID)
      .get()
  );
  await assertFails(
    bob.collection("worlds").doc(WORLD_ID).collection("versions").get()
  );
});
