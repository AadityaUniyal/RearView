# Running RearView on an Oracle Cloud Always Free VM

This takes RearView from nothing to `https://NAME.duckdns.org` on one Oracle Cloud Always Free machine, at no
cost. It builds on [DEPLOY.md](DEPLOY.md), which explains the containers, the volume and the settings; this page
only adds what is particular to Oracle Cloud and DuckDNS.

Oracle's limits and rules below were read from its own pages in December 2026
([Always Free resources](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm),
[Free Tier](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier.htm)). They change; read those pages
again before you rely on a number here.

## What you get, and what to watch

| | Always Free allowance |
| --- | --- |
| Arm machines (Ampere A1) | 2 OCPUs and 12 GB of memory in total, as one machine or two |
| Disk | 200 GB of boot and block volumes together, in the home region |
| Traffic out | 10 TB a month |

RearView fits on one A1 machine with both OCPUs and all 12 GB. Both images are built and started on Arm in CI, so
nothing here is untested on that kind of machine.

Three things can take the machine away:

- **Going over the A1 allowance.** Oracle's Free Tier page says that if a tenancy has more than 2 OCPUs and 12 GB
  of A1 when its trial ends, every A1 instance is disabled and then deleted after 30 days, unless the account is
  upgraded. Create one machine of exactly 2 OCPUs and 12 GB, and no other A1 machine.
- **Looking idle.** Oracle may reclaim an Always Free machine when, over 7 days, its CPU use at the 95th percentile,
  its network use and (on A1) its memory use are all under 20%. A RearView archiving one city may well look
  like that. Oracle's pages do not say whether an account upgraded to Pay As You Go is spared; find out before
  you rely on it, and keep backups off the machine either way (below).
- **The home region.** Always Free machines can only be made in the tenancy's home region, which is chosen when
  the account is created. For India, pick Mumbai or Hyderabad then.

## 1. Accounts (yours to create)

- An **Oracle Cloud** account. Sign-up asks for a card to check identity; Always Free resources are not charged.
- A **DuckDNS** account at [duckdns.org](https://www.duckdns.org). Add a name, such as `rearview`; the page shows
  your token. The token can change your name's address, so keep it out of the repository, chat and screenshots.

## 2. Make the machine

In the Oracle Cloud console, **Compute → Instances → Create instance**:

1. **Image:** Canonical Ubuntu 24.04. **Shape:** Ampere, `VM.Standard.A1.Flex`, with 2 OCPUs and 12 GB of memory.
2. **Networking:** let it create a virtual cloud network and a public subnet, and give the machine a public IPv4
   address.
3. **SSH keys:** let it make a key pair and download the private key, or paste your own public key.
4. In the advanced options, set **Allowed IMDS version** to **Version 2 only**. This is the "require tokens for
   the metadata service" that [SECURITY.md](SECURITY.md#what-the-deployment-must-do) asks for: the old endpoints
   then answer 404, and only requests made the version 2 way get an answer. On a running machine the same setting
   is on the instance's page, under the instance metadata service
   ([Oracle's page](https://docs.oracle.com/en-us/iaas/Content/Compute/Tasks/gettingmetadata.htm)).
5. Create it. If Oracle answers "out of host capacity", it has no free Arm machines in that availability domain
   right now: choose another availability domain, or try again later.

Note the machine's public IP address from its page.

## 3. Open ports 80 and 443

Traffic passes two firewalls, and both have to let it in.

**Oracle's, on the subnet.** Open the subnet's security list (**Networking → Virtual cloud networks → your network
→ Security → the default security list**) and add ingress rules from source `0.0.0.0/0`:

| Protocol | Destination port | For |
| --- | --- | --- |
| TCP | 80 | Let's Encrypt's check, and sending plain HTTP on to HTTPS |
| TCP | 443 | HTTPS |
| UDP | 443 | HTTP/3, which Caddy also offers |

Port 22 for SSH is already there.

**The machine's own.** Connect over SSH (the user is `ubuntu`):

```bash
ssh -i path/to/private.key ubuntu@MACHINE_IP
```

Oracle's Ubuntu images come with their own `iptables` rules. Oracle warns not to use `ufw` on them ("Using UFW to
edit rules might cause an instance not to boot") and not to remove its rules for the boot disk, so add rules
next to them instead. List the `INPUT` rules with their numbers:

```bash
sudo iptables -L INPUT -n --line-numbers
```

If there is a `REJECT` rule, the new rules must come before it. Put its line number in place of `N`:

```bash
sudo iptables -I INPUT N -p tcp -m multiport --dports 80,443 -m conntrack --ctstate NEW -j ACCEPT
sudo iptables -I INPUT N -p udp --dport 443 -j ACCEPT
```

Keep the server away from the metadata service as well, so that not even a container that has been fooled into
it can ask for the machine's credentials. Docker passes container traffic through a chain named `DOCKER-USER`
and leaves the rules in it alone:

```bash
sudo iptables -N DOCKER-USER
sudo iptables -I DOCKER-USER -d 169.254.169.254 -j REJECT
```

Save all of it so it comes back after a restart. Do this now, before Docker is installed, so Docker's own rules
are not saved with it:

```bash
sudo apt update
sudo apt install -y iptables-persistent
sudo netfilter-persistent save
```

## 4. Point the name at the machine

The name follows the machine's address through DuckDNS's update address. Without `ip=`, DuckDNS takes the address
the request comes from, so the machine keeps its own name up to date. Put the token in a file only you can read,
then make a script that sends it every 5 minutes:

```bash
mkdir -p ~/duckdns && cd ~/duckdns
read -rs -p "DuckDNS token: " t && printf '%s' "$t" > token && unset t && echo
chmod 600 token
cat > duck.sh <<'EOF'
#!/bin/sh
echo "url=https://www.duckdns.org/update?domains=rearview&token=$(cat ~/duckdns/token)&ip=" \
    | curl -s -o ~/duckdns/duck.log -K -
EOF
chmod 700 duck.sh
./duck.sh && cat duck.log
```

Put your own name in place of `rearview`. The log says `OK` when the update worked and `KO` when the name or
token is wrong. The token goes to curl on its standard input, so it never shows in the process list. Then run it
every 5 minutes:

```bash
(crontab -l 2>/dev/null; echo '*/5 * * * * ~/duckdns/duck.sh >/dev/null 2>&1') | crontab -
```

Check from your own computer that `nslookup rearview.duckdns.org` gives the machine's address.

## 5. Install Docker

These are Docker's own steps for Ubuntu ([docs.docker.com](https://docs.docker.com/engine/install/ubuntu/)), which
cover Arm machines:

```bash
sudo apt install -y ca-certificates curl git
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
sudo chmod a+r /etc/apt/keyrings/docker.asc
sudo tee /etc/apt/sources.list.d/docker.sources <<EOF
Types: deb
URIs: https://download.docker.com/linux/ubuntu
Suites: $(. /etc/os-release && echo "${UBUNTU_CODENAME:-$VERSION_CODENAME}")
Components: stable
Architectures: $(dpkg --print-architecture)
Signed-By: /etc/apt/keyrings/docker.asc
EOF
sudo apt update
sudo apt install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo usermod -aG docker ubuntu
```

Log out and back in so the group takes effect. Being in the `docker` group is as good as being root, so give no
one else this account.

## 6. Start RearView

```bash
git clone https://github.com/AadityaUniyal/RearView.git
cd RearView
docker compose run --rm -T server new-master-key >> .env
echo "REARVIEW_DOMAIN=rearview.duckdns.org" >> .env
chmod 600 .env
```

Copy the `REARVIEW_MASTER_KEY` line from `.env` somewhere safe, away from the machine: without it, stored feed
keys cannot be read. Then create the first admin. You type the password at the prompt, twice:

```bash
docker compose run --rm server create-admin --store /data/rearview --name NAME
```

Build and start everything. The first build on the machine takes several minutes:

```bash
docker compose --profile https up -d --build --wait
docker compose logs proxy
```

The proxy's log says when Let's Encrypt has signed the certificate. Open `https://rearview.duckdns.org`, sign in
at `/admin`, and add the city's feeds.

## 7. Check it

From your own computer:

```bash
curl -sI https://rearview.duckdns.org/api/health
curl -sI http://rearview.duckdns.org/
```

The first answers `200` with a `strict-transport-security` header; the second sends you on to `https://`.

On the machine, check that the containers cannot reach the metadata service. This asks it from the web container
in the way version 2 needs, and should print `blocked`:

```bash
docker compose exec web node -e "fetch('http://169.254.169.254/opc/v2/instance/',{headers:{Authorization:'Bearer Oracle'},signal:AbortSignal.timeout(5000)}).then(r=>console.log('reached',r.status),()=>console.log('blocked'))"
```

Restart the machine once (`sudo reboot`), and check all three again: the firewall rules, the DuckDNS job and the
containers (`restart: unless-stopped`) should all come back without help.

## 8. Keep it

- **Updates:** `git pull`, then `docker compose --profile https up -d --build --wait`, as in
  [DEPLOY.md](DEPLOY.md#day-to-day).
- **Backups:** make them as [DEPLOY.md](DEPLOY.md#day-to-day) shows, then copy them off the machine, for example
  with `scp ubuntu@MACHINE_IP:RearView/backups/*.tgz .` from your own computer. A reclaimed machine takes its disk
  with it.
- **Ubuntu updates:** Ubuntu installs security updates on its own. Reboot now and then when
  `/var/run/reboot-required` exists.
