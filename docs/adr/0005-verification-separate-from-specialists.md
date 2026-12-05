# Verification is a separate pass

The specialist that proposes a finding is the worst judge of it. High-severity findings, and findings whose confidence is below 0.7, are checked again by the verifier. The verifier receives the file at the commit and the evidence snippet. It does not receive the specialist's reasoning as something to trust. It returns confirmed, downgraded, or rejected. Rejected findings stay in the database and are left out of the draft.
