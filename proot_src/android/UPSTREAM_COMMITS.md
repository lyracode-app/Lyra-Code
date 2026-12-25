# Lyra .9 upstream commits

Merged from master on 2026-12-25.

- `313522956f1b189a231ae26e06b345c323eb8f44` path: reach paths behind directories that cannot be stat()'d
- `f19f447efd46517e8ded09f54711900cd854f623` event: kill the tracees when PRoot itself is killed
- `b9e6d7ded49a460e476937b1f421bf2e6d0ad99c` event: unblock the signals PRoot handles
- `dd0827cf08ced90806dba1255c063519f9b9e12d` netlink: put the replies in the receive queue of the emulated socket
- `8b7be75dc8a928fb9bc06b16f553a8776e51b035` path: rule out bindings without comparing whole paths
- `36672791c2c5ffd5ff45c70210c06f6773bb5b1c` pipe_shadow: keep the timer running across events
- `ec7cad07f7d8354661d13438584b6dd18dcf8910` tracee: give a new child the ABI of its parent on x86_64
- `aa04975c8b1945edb0ec1b28d82cf94c4052d20b` tracee: don't wait for the end of a clone(2) in the new child
- `cd5e89618720edde4569d081247e2383291dc973` seccomp: filter some syscalls by their arguments
- `8445136445e5eece2edd959507fac447b846f716` syscall: finish the syscalls PRoot answers at their first stop
- `568193a6cd9f0c67d239f9c8ada58c0cf81db1cf` reg: name the syscalls that finish at their first stop in the log
- `514721dcc6d42f991fc24538660997934c791050` tests: wait for the next server in test-5e7a398d
- `6d19f1fe515a0c2ac4394175c23f801db4b5790a` syscall: make the stat(2) family in place of the tracee
- `0d19bc17f5215b82f1f3dcc37580a98b8a039570` syscall: make readlink(2) in place of the tracee
- `1c151a7fdfcf2c8226b5f940e242d1d1edebb757` event: keep the exit stage of a fork on kernels before Linux 4.8
- `335b607b01cda1b9fef203ba08a2beb4e7978778` link2symlink: count the links of a descriptor with fstatat
- `d9c261f385bec50db91c59fc02e9d271eeae260d` ptrace: forget the dead tracees that the kernel reported
- `b1d5bc983ff1ea3cc5a75f014573c923bf2925d9` link2symlink: leave a removed file without links
- `e702a65d0d3cec1e117bcf9d1d2667808efcbe52` ptrace: report the death of a tracee to a tracer that ignores SIGCHLD
- `106125947cd66258fa27b03837046f69e58a5cd0` tracee: don't lose the new processes of a nested PRoot
- `9feea11cc5bc342af8eddc86c1c90782116a55f0` ptrace: deliver signals to a tracer that is waiting
- `334e5204577288cb7c526be65b6668afde0aae95` syscall: don't get stuck on a pipe that a tracee splices
- `467602becbcdc6a5eb82bd47ac3a70f269fbc04c` tracee: kill the new children whose creator died too early
- `50d66134d0d9753a7fd7dfa70d243997093633a1` tracee: don't wait for a killed vfork(2) before Linux 3.3
- `c512f862cacd5272a9ec8918ad5b44efa3ee2d59` socket: translate sendto(2) on ARM before Linux 3.6
- `fc34724b5b625eb679ba85ee83f585bb2fcb8391` netlink: report the size of a peeked message before Linux 3.4
- `c7bbe8a635193fdadd3d28d5b654d737212ac3f6` exit: find the program of a nested PRoot before Linux 3.7
- `6957a7859ec0207d141af76c6586f45508486f5e` tests: don't require what Linux 3.1 doesn't support
- `d42e59b62f7c92d6aacfe2088bd40949f196c350` ashmem_memfd: don't write into the tracee on ftruncate(2)
- `b8e390d58c29ba07fa9976962684807db630bbb7` seccomp: pass the right length to ftruncate64(2)
- `4cb7d24d5640ce96c165a0cc34d7173b0fc1adae` ashmem_memfd: support ftruncate64(2) and fstat64(2)
- `a6d79ec24a5392307eff0bb9898bd6a8e313211d` statx: don't emulate a syscall blocked by SIGSYS twice
- `fa47fd4c66b41e39eff32b3d0f2e168f283b0aaa` seccomp: don't repeat the syscall made after a SIGSYS
- `0e82489b969f36f41582f1911d01cae817438a42` ashmem_memfd: support statx(2)
- `9fe20ae3ab63464e6a01fc8a65ebcd5fe277cdc7` ashmem_memfd: support newfstatat(2)
- `03b831a8bbe91e2ee9501d4cdd1f3ef32b99f12a` statx: report the device of the file when emulated

# Lyra .8 upstream commits

Merged from master on 2026-11-30.

- `90dcaa7e1864f4d54c1c34977eee6b0ec322d948` binding: remove an emulated tmpfs once no binding leads to it
- `4d8b3f3ee454392da9e0be6e4676ca7df791ccdb` syscall: emulate the mounts bubblewrap 0.12 makes through descriptors
- `b3b200563a1d4e76d73fc09e3900c196a272f295` path: keep the final dot of a name in chop_finality()
- `95286f984b9b396b67ba9896210c677185e90f49` syscall: emulate the second pivot_root(2) bubblewrap makes
- `d5d827eb5db7b62db5a8223f7f099b6b5005178f` syscall: always emulate chroot(2), with the bindings below the root
- `c19d19bcae928c65ae1493109fd4e14aa7d92ce9` path: tell the f2fs bug probe result through a pipe
- `2d26e345deb462c1d11f02cd36d857b0c2c67ac9` binding: keep the source of a bind mount the guest removes
- `605df1f6653b0548bb3b67ff53f8b2bd58610068` netlink: follow the descriptor tables with the emulated sockets
- `61c34623fe38a649408ef22346718617169d51df` syscall: report the working directory a mount covers, fail chdir(NULL)
- `1379227b2832b6a2f282fccd100be14b5af816d7` netlink: answer the requests written to emulated sockets
- `f33ccb4ed286abceb6e35a92ea3b33e751147055` netlink: emulate the sockets of 32-bit x86 programs too
- `da759b453f0bdbf1584920afb870b4681bde8435` netlink: keep the substitute of a non-blocking socket non-blocking
- `7cbed09235d18cdb4be8eed456038608c10a29a0` tests: don't call get_current_dir_name() in test-83a7de63
- `d200dae23bda79ba0a3e9c8a463199b34178e68b` syscall: give long socket paths to the kernel through a symlink
- `a52967cfe51515aa162b4a1cfecc66d8b1aaad00` syscall: bind a socket path that fills sun_path through a symlink too
- `0055b1fac65554398715dbbe6ffb3b5c2db5a402` syscall: rename a socket bound under a temporary name into place
- `35d8ebb049b9451477e8cda73dfe76f3905e5cb3` syscall: detranslate the sources of the messages received
- `e4e22be526688cc67e01e1a3e2a51909ddd3109b` tests: remove the directory of test-423b0f9d
- `75f920f996896653fc75dcc13ca2650429c68a28` tests: accept the socket an older kernel leaves after a failed bind
- `fcef73eee1f271e93be06de71de8257c3870024f` kompat: filter only the syscalls the host kernel needs emulated
- `32defc010cae724646906dbbaffa060c77a97f6c` fake_id0: reuse the lstat(2) of each path component
- `0ab53f205e0dfb9356cd5483e03dc86b5113ecab` statx: don't translate the path once again at the exit stage
- `0af8715fc9cb880cdccd040e3f93da10c21370c2` fake_id0: access the owner of stat(2) results at once
- `9d3649aa71ea2436010b81eb84f5e1b9fee7f52d` syscall: ask for the exit stage only when it has work to do
- `4006c630fb98f3255c8908b730233848654b27e5` event: don't ask the kernel for the data of PRoot's seccomp filter
- `543566106a8886bf052730d91d776d90f42c2cf5` path: tell extensions the target of a final symlink is final
- `c071fbd039688f1d4095a34ed5eefbeb90cb7bcc` statx: emulate statx(2) only when the kernel lacks it
- `7dd8a4ac0ccb70519000e3f743ce5c30cde4467d` syscall: shadow the read end of a pipe when it is created
- `48c903d54f1842eca0d3c00267b6de92cecdd740` syscall: don't stop the tracees at close(2)
- `29867df354b8d21b267279e8e3fa7b031c3a4671` execve: transfer the ELF auxiliary vectors in bulk
- `a6f2dc7c30f2d8d220a430eaaf0b00f9244b32b6` execve: read the ELF program headers by batches
- `16e4d2a04743e094b577d84fea6f5e553ef85010` fake_id0: ask for the exit stage only when it has work to do
- `0e4287546a7df1a7f4395c75f7eca8b62d5f2cc9` link2symlink: don't readlink(2) a path known not to be a symlink
- `d50bbe7375193e228d5f01fc49a2ddbf0ee87a3e` tracee: tell the register layout of each bank on aarch64
- `31b173a5ca8c88a90d970fc3a68742c5e39b7980` fake_id0: handle the socket syscalls made through socketcall(2)
- `5fcbf10f06636c5ab3125974d527f0433e2a672f` link2symlink: resolve an intermediate as the file it stands for
- `4f8c813a7f820ac1b5fcd49967ae99e16ee9d428` link2symlink: keep the files of chains out of directory listings
- `482e5bdb8b1a47e2626128bc574c81566f2b50ca` link2symlink: don't replace a file to record a link count
- `cfcb6233b20defb4c9f9ed4bd9eb10a6485afd81` link2symlink: keep the files of a chain where they are
- `215fa9f90aeaac70bf9a6580997449cef13c29bf` link2symlink: follow a chain whose directory was renamed
- `4f19ecffb4e9b6df71bf4bc5ad12057d69f0b4b3` event: exit with 128+signal when the program dies of a signal
- `c0b2d098469a64a88c0a7e240b1a1dc252988cdb` tests: take a helper of test-4cb68feb only if it prints its report

# Lyra .7 upstream commits

Merged from master on 2026-11-20:

- `7471c713607fbdf65236ba522aca3c0fdc38d1cc` link2symlink: name dup'ed descriptors after their link
- `52d65a4dc140ca554d241a1438ddd4f6b00c9813` Correct the urls to source code repo (home page)
- `296227f80d4be1c48c36224954eb8c0380a643cb` binding: free a list of bindings without looking up its tracee
- `4efb79f980f5d7a6a089a6feeb3e8eedda366277` syscall: give unshare(CLONE_NEWNS) a copy of the bindings
- `b43244e12de5a46ccc563d6aec8e062437a82f0b` fake_id0: check chroot(2) against the bindings with its guest path
- `3c6912e7d01c91cba4e7d86a1ef8157fc27bc949` binding: free the bindings that are dropped

# Lyra .6 upstream commits

Integrated on main from 8bf810c through b27d81a, inclusive (40 commits).
The merge records the complete upstream history as its second parent.
Runtime and test changes are applied in upstream order as a net delta
from e2d843e; main had already integrated that baseline on a separate
history. Existing Lyra adaptations are preserved.

AGENTS.md is kept at its existing main version as required by the local
contributor policy. The upstream instruction-only commit ab7c1c5 is
recorded in the merge history without changing this file.

- `8bf810ccc433ff3e4d615467d5dec7118e3d6c92` compat: fix build with glibc 2.43
- `032f82d579c3fc45e111b04d6c9c50d38d629ecb` link2symlink: decrement link counts once the kernel removed the name
- `bd16a7d6b7462f754836c75503d12c00f9b770f5` link2symlink: ignore syscalls whose translation failed
- `bffb58da8b3a3765298d6cd82c3fdde97262249e` link2symlink: report the error a faked hard link failed with
- `87c4109a528e8eeec3259fd230b9f73f99c95367` link2symlink: leave broken faked hard links to the kernel
- `03aea836179e5fec9c4cb6ea8eb05a6145ef55b9` link2symlink: reserve the intermediate before moving the file
- `05a93edfc85fe53d5107f2f0b0cd21e31a7c61bb` link2symlink: read link counts of 10000 and more
- `fa47780ce5576eb22d2f779d700a44640d957529` link2symlink: let 9999 files of the same name be linked
- `1ce2525b3c30276ffd08fe35accc081921151918` link2symlink: give faked hard links the d_type of their file
- `355f840ea50c9756a2c74b94cf96e9010691cf57` hidden_files: leave failed getdents(2) alone
- `b8b3e6280bc52d5e61c78131bd5a33738714a3c1` hidden_files: parse the getdents(2) records of 32-bit tracees
- `968ae1be84c69a607dbcd43ee514ab04753d60c5` link2symlink: link symbolic links as symbolic links
- `1f25aa4565f9dd55cbc6c8cda00b58def4530e5c` fake_id0: leave the mode of statx(2) targets alone
- `a848b4d3ed4cb89be4332dd65212637781af88dd` seccomp: let statx(2) and statfs(2) emulated on SIGSYS be seen as such
- `41aefbb57192a58cc13a7dde0b3d0742468a0474` tests: let the empty-argv tests pass on Linux 5.18 and later
- `10142fe81b67d74e568e9c7956c3c157ad219455` tests: compare long shebang lines with the running kernel
- `abd681c591c981c048c5030a3982acae519ae15c` tests: sample the initial brk before stdio grows the heap
- `8177373e4f61452bdf699a998e331e304f646d67` tests: don't stop test-8d3c07f5 on the refused ln
- `84a584bb6f9882406ce97dcef18c2f0cf753db70` tests: make the climbing symlinks of test-hhhhhhhh without ln -r
- `ee6543334a67261d19e7023ae5eb30af5a7ad4f3` tests: remove all the temporary files of test-6b5a254a and test-aaaaaaaa
- `798b9900e8412afc99a1a7835e3e339a004f8af2` tests: run gdb in batch mode
- `00d00fdf1bfad780465fda8db74ddcb04135de93` tests: keep the temporary files of the suite in the repository
- `67ae659dd0fdc73d041c9999f13ba34ef6d0d51d` cli: let the parent remove the glue when the program can't be run
- `8a4484daa2e31614d52d9d3e715d680f99a0c8e6` tests: leave the system files of the host alone
- `1d0e732f1770d7f8dd1254f072c85da2060e5f7e` path: keep the guest path which() finds the program at
- `345dbd4a5f9822d20964cc32d49e966f86eccbfd` syscall: remove the sockets bound to a shorter host path at exit
- `8f1029094bea9b82c71d0fe928e39f95fa7aa58b` link2symlink: don't negate an unsigned index into a file name
- `c6880fcf8f4bbc85e200cc04589062754805fbc9` link2symlink: link the faked hard link linkat(AT_SYMLINK_FOLLOW) follows
- `be783d156fe28e1897a54a2d0b52439397275cf8` path: keep the final component of the command given to -q
- `e921710eb80a06d1dd5448212e580b0f5fd7d8c9` tests: let the suite run on Termux
- `3c6aa6f8ec7a3bb6dd7b5f694d065b34ff89dec1` tests: don't rely on /tmp nor LD_SHOW_AUXV on Android
- `79ed0997d7d2a4d330e4fd3f627884d8b9ebeda4` tests: include the headers GCC 14 and later require
- `0a829ba1a904a1164a3d6a309423edc28fd67611` tests: accept the AT_HWCAP recent versions of glibc print
- `fa7eda41b0c879020613662aba65dd7ca98a0f3b` tests: don't run uutils as the fake qemu of test-2401b850
- `9baa08b4b76d084edc3df73f7707bd3c4ad58d36` ci: run the test suite on Ubuntu 26.04 for amd64 and arm64
- `ab7c1c533d423ac91a658b752a5c263d53cbce9b` Update AGENTS.md
- `ef54aad14cda4b01f702557b39131163eae362d2` tracee: don't restart a held child that was killed meanwhile
- `37f5cef73d1d79e22c4f48b491e9a5c1bd16d8c3` tracee: don't register a child that died before its fork event
- `83c31d2d4099f75d225ea2bdc0f784920945cabf` tracee: hand the leader's PID over to a thread calling execve(2)
- `b27d81a68d765f3462e807f4a14e01a03f8e89ea` tracee: replace a leftover entry instead of aborting

# Lyra .5 upstream commits

Applied to main in this order, including both endpoints:

- `9688d01e5ab46e07ec8d207f9f470331e1fe2c3a` fake_id0: read unterminated result string by length
- `4a1dbac41fc25db96b7a6211e474b08bf93312ee` fake_id0: replay fstat for descriptors that aren't paths
- `7f2fab0fb3a9e15f63ac47497ebc29d72281206e` link2symlink: count faked hard links in the emulated fstat
- `0439248ae494c1b10c796e34d90ec497499c1aac` sysvipc: back shared memory with memfd where /dev/ashmem is closed
- `04c28b7dd1efed8de1df02a887f25d0d0ed8192c` fake_id0: keep the group when chown(2) passes -1 for it
- `77310de75b126b2667b652dfee7cde08f9ec4af2` fake_id0: apply chmod through /proc/self/fd to the open file's record
- `54733e84c38d12a0a163c68926e2392fa08cbb1a` fake_id0: apply chmod modes to the real file as well
- `ea0e9b6d41d340eebf896742604f6b40cf22ff0b` fake_id0: record only the permission bits of a chmod mode
- `fdbed740dfe4fbfe3669b3db2e62e42bfd72a9b1` fake_id0: record fchmodat2(fd, "", mode, AT_EMPTY_PATH)
- `788c48205be6199b5f2076ae5304277588f978b9` fake_id0: write the chmod record once the kernel has applied the mode
- `38a60cbed019a8f12e698f5fb8d869e83564ad2b` fake_id0: follow mode changes made through POSIX ACLs
- `1a41a193e809b53942a0c708540ab2962632d28f` fake_id0: compare statx's group with the real gid, not the uid
- `cf393e0ea3ee56421ff0becf5ef7901519a2a8f2` fake_id0: apply ownership records to statx
- `ccd4b745b474cb67dc0bcec8eeddd5667391dac9` fake_id0: apply ownership records to fstatat(fd, "", AT_EMPTY_PATH)
- `32d70f75743de0f76c19db123f4ee549fc4af5cb` fake_id0: keep the id mapping of fstatat(AT_EMPTY_PATH) on non-files
- `66b112ed38c6433d63f9e55e2d5fd5241fd75d5e` fake_id0: move ownership records on renameat2
- `53b2159cda491892168bc591084d7082f2ff270c` fake_id0: name the record of "dir/" after "dir"
- `e8a6c0ebe02a7acde4a3fa60399f1fc158d892f0` fake_id0: remove orphaned records along with their directory
- `4a27ca61ff7a800cdcac3bc616929bba7a484c74` fake_id0: move records once the kernel has renamed the file
- `9bd53079d25737ac739e1210cd490c49377d0cbe` seccomp: run fork(2) as clone(2) when the outer policy rejects it
- `e2d843ee6dab076ea0ed1ffd5d0ea12232185499` seccomp: give the child of fork(2) run as clone(2) its registers back
