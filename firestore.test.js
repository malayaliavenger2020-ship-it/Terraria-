const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_owner_01";
const BOB_UID = "bob_member_02";
const EVE_UID = "eve_intruder_03";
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

function makeWorldPayload(ownerUid, memberUids = [ownerUid], inviteCode = INVITE_CODE) {
  const now = pastDate(2000);
  return {
    name: "Calamity Co-op",
    inviteCode,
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

function makeMemberPayload(uid, memberUids, deviceModel = "Android Device") {
  const now = pastDate(1000);
  return {
    uid,
    displayName: uid,
    deviceModel,
    ramTotalMb: 8192,
    ramAvailableMb: 4096,
    abi: "arm64-v8a",
    connectionState: "ONLINE",
    memberUids,
    lastSeenAt: now,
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

function makeVersionPayload(uploadedByUid, memberUids, versionNumber = 1, chunkCount = 1) {
  return {
    versionNumber,
    status: "UPLOADING",
    rawSizeBytes: 102400,
    compressedSizeBytes: 40960,
    chunkCount,
    chunkSizeBytes: 512000,
    rawSha256: HASH_A,
    compressedSha256: HASH_B,
    uploadedByUid,
    uploadedByDevice: "Android Device",
    parentVersionId: "",
    fencingToken: 1,
    notes: "World snapshot",
    memberUids,
    createdAt: pastDate(1000),
  };
}

function makeChunkPayload(uploadedByUid, memberUids, chunkIndex = 0, sha = HASH_A) {
  return {
    chunkIndex,
    payload: "H4sIAAAAAAAAA+3BMQEAAADCoPVPbQ0PoAAAAACAPwG4A2t2AAEAAA==",
    byteLength: 42,
    chunkSha256: sha,
    uploadedByUid,
    memberUids,
    uploadedAt: pastDate(500),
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

test("Atomic createWorld batch writes world, invite, member, and lock together", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  const worldRef = alice.collection("worlds").doc(WORLD_ID);
  const batch = alice.batch();
  batch.set(worldRef, makeWorldPayload(ALICE_UID));
  batch.set(alice.collection("invites").doc(INVITE_CODE), {
    inviteCode: INVITE_CODE,
    worldId: WORLD_ID,
    worldName: "Calamity Co-op",
    ownerUid: ALICE_UID,
    createdAt: pastDate(1000),
  });
  batch.set(worldRef.collection("members").doc(ALICE_UID), makeMemberPayload(ALICE_UID, [ALICE_UID]));
  batch.set(worldRef.collection("session").doc("lock"), makeUnlockedLock([ALICE_UID]));
  await assertSucceeds(batch.commit());

  // Ordered + limited query matches observeMyWorlds()
  await assertSucceeds(
    alice.collection("worlds")
      .where("memberUids", "array-contains", ALICE_UID)
      .orderBy("updatedAt", "desc")
      .limit(25)
      .get()
  );

  // Ordered + limited query matches observeMembers()
  await assertSucceeds(
    alice.collection("worlds").doc(WORLD_ID).collection("members")
      .where("memberUids", "array-contains", ALICE_UID)
      .orderBy("lastSeenAt", "desc")
      .limit(16)
      .get()
  );

  // Bob can look up exact invite code, cannot list invites or read world
  await assertSucceeds(bob.collection("invites").doc(INVITE_CODE).get());
  await assertFails(bob.collection("invites").get());
  await assertFails(bob.collection("worlds").doc(WORLD_ID).get());

  // Eve cannot spoof an invite pointing to Alice's world
  const eve = testEnv.authenticatedContext(EVE_UID).firestore();
  await assertFails(
    eve.collection("invites").doc("FAKECODE").set({
      inviteCode: "FAKECODE",
      worldId: WORLD_ID,
      worldName: "Spoofed",
      ownerUid: EVE_UID,
      createdAt: pastDate(500),
    })
  );
});

test("Bob joins via invite; owner-only settings and duplicate-join guards enforced", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();
  const eve = testEnv.authenticatedContext(EVE_UID).firestore();

  const worldRef = alice.collection("worlds").doc(WORLD_ID);
  const batch = alice.batch();
  batch.set(worldRef, makeWorldPayload(ALICE_UID));
  batch.set(alice.collection("invites").doc(INVITE_CODE), {
    inviteCode: INVITE_CODE,
    worldId: WORLD_ID,
    worldName: "Calamity Co-op",
    ownerUid: ALICE_UID,
    createdAt: pastDate(1000),
  });
  batch.set(worldRef.collection("session").doc("lock"), makeUnlockedLock([ALICE_UID]));
  await assertSucceeds(batch.commit());

  // Bob joins once
  await assertSucceeds(
    bob.collection("worlds").doc(WORLD_ID).update({
      memberUids: [ALICE_UID, BOB_UID],
      updatedAt: pastDate(500),
    })
  );

  // Duplicate self-join denied
  await assertFails(
    bob.collection("worlds").doc(WORLD_ID).update({
      memberUids: [ALICE_UID, BOB_UID, BOB_UID],
      updatedAt: pastDate(400),
    })
  );

  // Bob cannot create member doc with mismatched memberUids
  await assertFails(
    bob.collection("worlds").doc(WORLD_ID).collection("members").doc(BOB_UID)
      .set(makeMemberPayload(BOB_UID, [BOB_UID]))
  );

  // Bob creates member + updates lock memberUids atomically
  const joinBatch = bob.batch();
  joinBatch.set(
    bob.collection("worlds").doc(WORLD_ID).collection("members").doc(BOB_UID),
    makeMemberPayload(BOB_UID, [ALICE_UID, BOB_UID])
  );
  joinBatch.update(
    bob.collection("worlds").doc(WORLD_ID).collection("session").doc("lock"),
    { memberUids: [ALICE_UID, BOB_UID], updatedAt: pastDate(300) }
  );
  await assertSucceeds(joinBatch.commit());

  // Non-owner Bob CANNOT change world policy settings; Owner Alice CAN
  await assertFails(
    bob.collection("worlds").doc(WORLD_ID).update({
      retentionLimit: 2,
      updatedAt: pastDate(200),
    })
  );
  await assertSucceeds(
    alice.collection("worlds").doc(WORLD_ID).update({
      retentionLimit: 6,
      updatedAt: pastDate(200),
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

  await assertSucceeds(lockRefA.get());
  await assertFails(testEnv.authenticatedContext(EVE_UID).firestore().collection("worlds").doc(WORLD_ID).collection("session").doc("lock").get());

  // Mismatched memberUids on lock create rejected
  await assertFails(lockRefA.set(makeUnlockedLock([ALICE_UID])));
  await assertSucceeds(lockRefA.set(makeUnlockedLock([ALICE_UID, BOB_UID])));

  // Alice acquires lock (0 -> 1)
  await assertSucceeds(
    lockRefA.update({
      status: "LOCKED",
      hostUid: ALICE_UID,
      hostName: "Alice",
      hostDevice: "Device A",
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

  // Bob cannot steal or release Alice's active lock
  await assertFails(
    lockRefB.update({
      status: "LOCKED",
      hostUid: BOB_UID,
      hostName: "Bob",
      hostDevice: "Device B",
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

  // Alice renews and cleanly releases
  await assertSucceeds(
    lockRefA.update({
      heartbeatAt: pastDate(100),
      expiresAt: futureDate(95000),
      connectedPlayerUids: [ALICE_UID, BOB_UID],
      updatedAt: pastDate(100),
    })
  );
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

  // Bob acquires lock (1 -> 2)
  await assertSucceeds(
    lockRefB.update({
      status: "LOCKED",
      hostUid: BOB_UID,
      hostName: "Bob",
      hostDevice: "Device B",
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

test("Expired host lease can be safely released/taken over by partner", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(alice.collection("worlds").doc(WORLD_ID).set(makeWorldPayload(ALICE_UID, [ALICE_UID, BOB_UID])));
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("worlds").doc(WORLD_ID).collection("session").doc("lock").set({
      status: "LOCKED",
      hostUid: ALICE_UID,
      hostName: "Alice",
      hostDevice: "Device A",
      leaseId: "lease_stale_001",
      fencingToken: 3,
      endpointHost: "100.64.0.10",
      endpointPort: 7777,
      transportType: "MESH_VPN",
      connectedPlayerUids: [ALICE_UID],
      memberUids: [ALICE_UID, BOB_UID],
      acquiredAt: pastDate(200000),
      heartbeatAt: pastDate(150000),
      expiresAt: pastDate(60000),
      updatedAt: pastDate(150000),
    });
  });

  await assertSucceeds(
    bob.collection("worlds").doc(WORLD_ID).collection("session").doc("lock").update({
      status: "LOCKED",
      hostUid: BOB_UID,
      hostName: "Bob",
      hostDevice: "Device B",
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

test("Versions and chunks enforce uploader ownership, hash integrity, memberUids parity, and pagination", async () => {
  const alice = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bob = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(alice.collection("worlds").doc(WORLD_ID).set(makeWorldPayload(ALICE_UID, [ALICE_UID, BOB_UID])));
  const verRefA = alice.collection("worlds").doc(WORLD_ID).collection("versions").doc("v1_alice");
  const verRefB = bob.collection("worlds").doc(WORLD_ID).collection("versions").doc("v1_alice");

  // Mismatched memberUids on version create rejected
  await assertFails(verRefA.set(makeVersionPayload(ALICE_UID, [ALICE_UID], 1, 1)));
  await assertSucceeds(verRefA.set(makeVersionPayload(ALICE_UID, [ALICE_UID, BOB_UID], 1, 1)));

  // Bob CANNOT inject chunks into Alice's UPLOADING version
  await assertFails(verRefB.collection("chunks").doc("0").set(makeChunkPayload(BOB_UID, [ALICE_UID, BOB_UID], 0)));

  // Out-of-bounds chunkIndex >= chunkCount rejected
  await assertFails(verRefA.collection("chunks").doc("1").set(makeChunkPayload(ALICE_UID, [ALICE_UID, BOB_UID], 1)));

  // Invalid chunk hash rejected
  await assertFails(verRefA.collection("chunks").doc("0").set(makeChunkPayload(ALICE_UID, [ALICE_UID, BOB_UID], 0, "not-a-sha256")));

  // Alice uploads valid chunk 0
  await assertSucceeds(verRefA.collection("chunks").doc("0").set(makeChunkPayload(ALICE_UID, [ALICE_UID, BOB_UID], 0)));

  // Bob CANNOT commit Alice's version or hijack world pointer
  await assertFails(verRefB.update({ status: "COMMITTED", committedAt: pastDate(100) }));

  // Mismatched activeRawSha256 in atomic commit batch rejected
  const badCommit = alice.batch();
  badCommit.update(verRefA, { status: "COMMITTED", committedAt: pastDate(100) });
  badCommit.update(alice.collection("worlds").doc(WORLD_ID), {
    activeVersionId: "v1_alice",
    activeVersionNumber: 1,
    activeRawSizeBytes: 102400,
    activeCompressedSizeBytes: 40960,
    activeRawSha256: HASH_B, // wrong hash!
    lastSavedByDevice: "Device A",
    lastSavedAt: pastDate(100),
    updatedAt: pastDate(100),
  });
  await assertFails(badCommit.commit());

  // Valid atomic commit batch succeeds
  const goodCommit = alice.batch();
  goodCommit.update(verRefA, { status: "COMMITTED", committedAt: pastDate(100) });
  goodCommit.update(alice.collection("worlds").doc(WORLD_ID), {
    activeVersionId: "v1_alice",
    activeVersionNumber: 1,
    activeRawSizeBytes: 102400,
    activeCompressedSizeBytes: 40960,
    activeRawSha256: HASH_A,
    lastSavedByDevice: "Device A",
    lastSavedAt: pastDate(100),
    updatedAt: pastDate(100),
  });
  await assertSucceeds(goodCommit.commit());

  // Uploading chunks to a COMMITTED version is rejected even for uploader
  await assertFails(verRefA.collection("chunks").doc("0").set(makeChunkPayload(ALICE_UID, [ALICE_UID, BOB_UID], 0)));

  // Bob CANNOT archive Alice's version or delete Alice's chunks
  await assertFails(verRefB.update({ status: "ARCHIVED" }));
  await assertFails(verRefB.collection("chunks").doc("0").delete());

  // Bob CAN query versions with ordered + paginated filter matching observeVersions()
  await assertSucceeds(
    bob.collection("worlds").doc(WORLD_ID).collection("versions")
      .where("memberUids", "array-contains", BOB_UID)
      .orderBy("versionNumber", "desc")
      .limit(10)
      .get()
  );
  await assertFails(bob.collection("worlds").doc(WORLD_ID).collection("versions").get());

  // Owner Alice CAN archive + batch delete her version and chunk
  await assertSucceeds(verRefA.update({ status: "ARCHIVED" }));
  const delBatch = alice.batch();
  delBatch.delete(verRefA.collection("chunks").doc("0"));
  delBatch.delete(verRefA);
  await assertSucceeds(delBatch.commit());
});
