# Validation snapshots through PR #121

The bundle preserves 20 original Git tips with their source, tests, build configuration and history. It needs the history of archived-tests through 6aa06dc72877a25d6e3f2d8b4b651e1133996e71. The original project at the archive root is unchanged.

Use a full clone. From this directory on archived-tests, verify the bundle and restore a snapshot into a detached worktree. Replace the example ref with any branch in the table.

~~~sh
git bundle verify validation.bundle
git bundle list-heads validation.bundle
git fetch --no-tags validation.bundle refs/remotes/origin/stable/v0.1.2/issue-118-119-tablet-validation
git worktree add --detach ../tablet-check FETCH_HEAD
~~~

The production column records the original source or reference revision, which may predate later fixes or combined builds. The validation tip is authoritative for restoring a run. Some historical branches contain multiple candidates. For the retired iOS recovery harness, use the parent of 9f05705 after fetching that tip.

| Original branch | Validation tip | Production / reference |
| --- | --- | --- |
| stable-v0.0.10-249018d8-forum-page-cache-validation | dc3a3e5be38733de1a5ec93710e5e31ca85c0884 | dc3a3e5be38733de1a5ec93710e5e31ca85c0884 |
| stable-v0.0.10-unsigned-ios-release-eda56a7-validation | 3c0a2a44654d79e7651911983db63e2ca1150eff | eda56a73e89900013af33a679ef394b31173d090 |
| stable-v0.0.9-02d3da2-changelog-11-validation | a797ad07dc136015723a01dbf775249b7a407f73 | 02d3da2d2ae1eb37ecc46478e058bc7b8a3d5d96 |
| stable-v0.0.9-download-queue-newest-first-5a62af6-863c4a2-70d0ffc-batch-validation | ee9752045a88b3d5126b374f78c90714eba814c6 | 863c4a243bbc90294e6e2313a99df8de8dcb3672 |
| stable-v0.0.9-download-queue-newest-first-5a62af6-863c4a2-validation | 70d0ffcf7ecc71e6c1c3d3001913f71da2d8cf77 | 863c4a243bbc90294e6e2313a99df8de8dcb3672 |
| stable-v0.0.9-fix-downloaded-content-loading-d76edbf-9be0117-validation | 40008a49627f64a7ee0207d0dc556327cd59e435 | 9be0117648cf40f10b5de365728030eb20ec61a0 |
| stable-v0.0.9-ios-retest-reliability-31a82bd-f191d1f-validation | f2fbdc8f6ae7481ab73cd396421e7db7372b7333 | 81de66eddb3ea834a9b8a9bb1b0e5b407d9728a7 |
| stable-v0.0.9-server-notice-31a82bd-a01dfc4-8849023-emulator | d5c9894582ea29875fef8b40142ddb7a127d6b0a | 45815fefbe766168c80514a925317d87b261e9e2 |
| stable-v0.0.9-server-notice-31a82bd-a01dfc4-validation | 81ba6678d7d2c72c80ca7eff378e4b14a2722fd0 | 45815fefbe766168c80514a925317d87b261e9e2 |
| stable-v0.1.0-6d07ed8a-fix-ios-home-network-recovery-9350813-validation | 9f057053c8d4ce9806dc8b52881976a6a91d6632 | 9350813111d66a1600bdb2ac70e45e2aac32c062 |
| stable-v0.1.0-download-management-f823ea6-cbz-validation | e88ac1aca6859714a83202658a2470208f8de63f | f823ea6c70d93efd4529f291deccc1e75d4fa37f |
| stable/v0.1.0/259d259-download-library-validation | 31d08f30d7751e8da79619d29aea3f3706e4677c | 259d2598ae2f2f81ae2346b31d996b502d95a301 |
| stable/v0.1.0/9c92944-crash-report-validation | 861d52b6d1d6c6d4ae6656bc32fd2be9f607e30b | 9c92944317cc44b4b1ee5a7acd3bbba1135fcc19 |
| stable/v0.1.0/diskcache-259d259-fad30a2-ios-validation | af475978881476b78572fe0879166cb32c7ff082 | fad30a2e63d3ca0e7d160a33954252da48d02317 |
| stable/v0.1.0/forum-reading-modes-d211f9a-9b0e8d3-validation | 65eb85ca65a84417d3041b3b1f276d36d4d7608b | 9b0e8d36aac3b6b0d03e724030373b9dc82e1b9e |
| stable/v0.1.0/reader-bars-crash-actions-8c3cec7-validation | 20c7c8ebfeef3c1fe07db06f9bf2d7a0e0258b39 | 8c3cec772bf1704baf6e391da9ebadb7c7aaeaf3 |
| stable/v0.1.1/dd19c65-failed-download-removal-40f164a-validation | fb4c2573c2223f71e0067d066681fed8a65ffc2c | 40f164ac01157bf8fe60cbee7654e5561f09dc23 |
| stable/v0.1.1/dd19c65-reader-content-6812441-validation | 1320180f48c7b39944170c1c3351407754c69709 | 68124419802b5fe113d5605b6292b3bc3482d564 |
| stable/v0.1.2/555f68f-fix-imported-favorites-and-link-colors-555f68f-validation | 6bfe91419420309e5612f040b73aa0491caa74c6 | 95c6a6bb588f88a6537adf68228532041a7a62e1 |
| stable/v0.1.2/issue-118-119-tablet-validation | 198da9b23b1d43d75858e1a1b3539f0411f3261d | f95b0f8c97004ddbf08e9a1e9e8582cba8df0b38 |

SHA-256 of validation.bundle

af70fde0908ce28cc8e9dca20e1116afdaf01825b61ae3d07b1e8098b860680a
