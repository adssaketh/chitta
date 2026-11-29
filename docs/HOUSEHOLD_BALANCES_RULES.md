# Firestore rule for members' balances (D307)

The app writes `households/{h}/balances/{uid}` (name, updatedMs, accounts: name and paise). The published rules do not know this path, so add
the block below inside `match /databases/{database}/documents { ... }` in the Firebase console (project cashew-saketh, Firestore, Rules), then Publish.
Nothing else in the rules changes, and the old Flutter app ignores this path.

```
match /households/{h}/balances/{uid} {
  // Only the person themselves writes (or removes) their own document, and only while a member.
  allow write: if request.auth != null
    && request.auth.uid == uid
    && exists(/databases/$(database)/documents/households/$(h)/members/$(request.auth.uid));
  // Read: your own always; others' only while the owner has "Show account balances to members" on.
  allow read: if request.auth != null
    && exists(/databases/$(database)/documents/households/$(h)/members/$(request.auth.uid))
    && (request.auth.uid == uid
        || get(/databases/$(database)/documents/households/$(h)).data.showBalances == true);
}
```

Note: Firestore collection queries (the app lists the whole `balances` collection) are allowed only when the rule is true for every document the query could match.
Because the read rule depends on the document (`uid`), the list query is allowed only if the rule can be proved for all documents; the `showBalances` branch makes that true
when the switch is on. Try it with a throwaway household first (a member's phone should see the other's list within about 3 seconds of the upload).
