#!/usr/bin/env python3
"""Create isolated Kardo build identities in an existing billed GCP project.

Run with an administrator account after reviewing this file. No keys are created.
Secret values are uploaded separately and never accepted as command arguments.
"""
import argparse
import json
from pathlib import Path
import re
import subprocess
import tempfile


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--project', required=True)
    parser.add_argument('--region', default='asia-south1')
    parser.add_argument('--repository-id', default='1487718045')
    parser.add_argument('--owner-id', default='143681986')
    parser.add_argument('--gcloud', default='gcloud')
    parser.add_argument('--identity-only', action='store_true', help='Create only service accounts and keyless identity federation, without build/storage resources.')
    args = parser.parse_args()
    project, region = args.project, args.region
    assert re.fullmatch(r'[a-z][a-z0-9-]{4,28}[a-z0-9]', project)
    assert args.repository_id.isdigit() and args.owner_id.isdigit()

    def call(*parts, check=True):
        result = subprocess.run([args.gcloud, *parts, '--project=' + project, '--quiet', '--format=json'], text=True, capture_output=True)
        if check and result.returncode:
            raise SystemExit('Google Cloud setup failed for ' + ' '.join(parts[:4]) + '\n' + result.stderr[-1500:])
        return result

    def exists(*parts):
        return call(*parts, check=False).returncode == 0

    def run(*parts):
        call(*parts)

    def binding(resource, identity, role, condition=None):
        command = [*resource, '--member=' + identity, '--role=' + role]
        command.append('--condition=' + (condition or 'None'))
        run(*command)

    number = str(json.loads(call('projects', 'describe', project).stdout)['projectNumber'])
    if not args.identity_only:
        billing = json.loads(call('billing', 'projects', 'describe', project).stdout)
        if not billing.get('billingEnabled'):
            raise SystemExit('Billing is not enabled for ' + project + '. Link an eligible billing account, resolve its project quota, then rerun. Use --identity-only to prepare keyless identities without build resources.')
    print('Preparing isolated Kardo ' + ('identities' if args.identity_only else 'build resources') + ' in ' + project, flush=True)
    apis = ['iam.googleapis.com', 'iamcredentials.googleapis.com', 'sts.googleapis.com', 'androidpublisher.googleapis.com', 'serviceusage.googleapis.com']
    if not args.identity_only:
        apis += ['cloudbuild.googleapis.com', 'secretmanager.googleapis.com', 'logging.googleapis.com', 'storage.googleapis.com']
    run('services', 'enable', *apis)
    accounts = {'submit': 'kardo-android-submit', 'build': 'kardo-android-build', 'play': 'kardo-play-publisher'}
    emails = {key: value + '@' + project + '.iam.gserviceaccount.com' for key, value in accounts.items()}
    for key, account in accounts.items():
        if not exists('iam', 'service-accounts', 'describe', emails[key]):
            run('iam', 'service-accounts', 'create', account, '--display-name=Kardo ' + key)
    if not args.identity_only:
        worker_pool = 'kardo-android'
        worker_machine = 'e2-standard-4'
        current_pool = call('builds', 'worker-pools', 'describe', worker_pool, '--region=' + region, check=False)
        if current_pool.returncode:
            run('builds', 'worker-pools', 'create', worker_pool, '--region=' + region, '--worker-machine-type=' + worker_machine, '--worker-disk-size=100')
        else:
            worker_config = json.loads(current_pool.stdout).get('privatePoolV1Config', {}).get('workerConfig', {})
            if worker_config.get('machineType') != worker_machine:
                raise SystemExit('Existing private worker pool ' + worker_pool + ' must use ' + worker_machine +
                                 ' to fit the regional 4-CPU quota. Update its machine type before rerunning bootstrap.')
        with tempfile.TemporaryDirectory() as directory:
            temporary = Path(directory)
            lifecycle = temporary / 'lifecycle.json'
            lifecycle.write_text(json.dumps({'rule': [{'action': {'type': 'Delete'}, 'condition': {'age': 1}}]}))
            for suffix in ('source', 'artifacts'):
                bucket = 'gs://' + project + '-kardo-' + suffix
                if not exists('storage', 'buckets', 'describe', bucket):
                    run('storage', 'buckets', 'create', bucket, '--location=' + region, '--uniform-bucket-level-access', '--public-access-prevention')
                run('storage', 'buckets', 'update', bucket, '--lifecycle-file=' + str(lifecycle))
            role = temporary / 'role.json'
            role.write_text(json.dumps({'title': 'Kardo isolated Android build submission', 'description': 'Create and observe Kardo builds using the dedicated worker identity.', 'stage': 'GA', 'includedPermissions': ['cloudbuild.builds.create', 'cloudbuild.builds.get', 'cloudbuild.builds.update', 'cloudbuild.operations.get', 'cloudbuild.workerpools.use', 'serviceusage.services.use']}))
            action = 'update' if exists('iam', 'roles', 'describe', 'kardoAndroidBuildSubmitter') else 'create'
            run('iam', 'roles', action, 'kardoAndroidBuildSubmitter', '--file=' + str(role))
            artifact_role = temporary / 'artifact-list-role.json'
            artifact_role.write_text(json.dumps({'title': 'Kardo build artifact listing', 'description': 'List the dedicated artifact bucket during Cloud Build artifact upload.', 'stage': 'GA', 'includedPermissions': ['storage.objects.list']}))
            action = 'update' if exists('iam', 'roles', 'describe', 'kardoArtifactObjectLister') else 'create'
            run('iam', 'roles', action, 'kardoArtifactObjectLister', '--file=' + str(artifact_role))
        binding(('projects', 'add-iam-policy-binding', project), 'serviceAccount:' + emails['submit'], 'projects/' + project + '/roles/kardoAndroidBuildSubmitter')
        binding(('projects', 'add-iam-policy-binding', project), 'serviceAccount:' + emails['build'], 'roles/logging.logWriter')
        binding(('iam', 'service-accounts', 'add-iam-policy-binding', emails['build']), 'serviceAccount:' + emails['submit'], 'roles/iam.serviceAccountUser')
        for suffix, key, role in [('source', 'submit', 'roles/storage.objectCreator'), ('source', 'build', 'roles/storage.objectViewer'), ('artifacts', 'build', 'roles/storage.objectCreator'), ('artifacts', 'submit', 'roles/storage.objectViewer')]:
            bucket_name = project + '-kardo-' + suffix
            condition = "expression=resource.name.startsWith('projects/_/buckets/" + bucket_name + "/objects/runs/'),title=KardoRunsOnly"
            binding(('storage', 'buckets', 'add-iam-policy-binding', 'gs://' + bucket_name), 'serviceAccount:' + emails[key], role, condition)
        # Listing is checked against the bucket, so it cannot use the runs/ object condition.
        binding(('storage', 'buckets', 'add-iam-policy-binding', 'gs://' + project + '-kardo-artifacts'),
                'serviceAccount:' + emails['build'], 'projects/' + project + '/roles/kardoArtifactObjectLister')
        for secret in ('keystore', 'store-password', 'key-alias', 'key-password'):
            name = 'kardo-upload-' + secret
            if not exists('secrets', 'describe', name):
                run('secrets', 'create', name, '--replication-policy=user-managed', '--locations=' + region)
            binding(('secrets', 'add-iam-policy-binding', name), 'serviceAccount:' + emails['build'], 'roles/secretmanager.secretAccessor')
    condition = " && ".join([
        "assertion.repository_id == '" + args.repository_id + "'",
        "assertion.repository_owner_id == '" + args.owner_id + "'",
        "assertion.ref == 'refs/heads/main'",
        "assertion.event_name in ['push', 'workflow_dispatch']",
        "assertion.environment == 'kardo-release'",
        "assertion.workflow_ref == 'Ratnakar-Ravada/kardo/.github/workflows/release-play.yml@refs/heads/main'",
        "(!('job_workflow_ref' in assertion) || assertion.job_workflow_ref == 'Ratnakar-Ravada/kardo/.github/workflows/release-play.yml@refs/heads/main')"
    ])
    providers = {}
    for purpose, key in [('build', 'submit'), ('play', 'play')]:
        pool = 'kardo-' + purpose + '-github'
        if not exists('iam', 'workload-identity-pools', 'describe', pool, '--location=global'):
            run('iam', 'workload-identity-pools', 'create', pool, '--location=global', '--display-name=Kardo ' + purpose)
        action = 'update-oidc' if exists('iam', 'workload-identity-pools', 'providers', 'describe', 'github-actions', '--workload-identity-pool=' + pool, '--location=global') else 'create-oidc'
        run('iam', 'workload-identity-pools', 'providers', action, 'github-actions', '--workload-identity-pool=' + pool, '--location=global', '--issuer-uri=https://token.actions.githubusercontent.com', '--attribute-mapping=google.subject=assertion.sub,attribute.repository_id=assertion.repository_id', '--attribute-condition=' + condition)
        principal = 'principalSet://iam.googleapis.com/projects/' + number + '/locations/global/workloadIdentityPools/' + pool + '/attribute.repository_id/' + args.repository_id
        binding(('iam', 'service-accounts', 'add-iam-policy-binding', emails[key]), principal, 'roles/iam.workloadIdentityUser')
        providers[purpose] = 'projects/' + number + '/locations/global/workloadIdentityPools/' + pool + '/providers/github-actions'
    variables = {'KARDO_GCP_PROJECT': project, 'KARDO_GCP_REGION': region, 'KARDO_BUILD_WIF_PROVIDER': providers['build'], 'KARDO_PLAY_WIF_PROVIDER': providers['play'], 'KARDO_BUILD_SUBMITTER': emails['submit'], 'KARDO_PLAY_PUBLISHER': emails['play']}
    print(json.dumps(variables, indent=2))
    if args.identity_only:
        print('Identity-only preparation complete. Billing, worker pool, buckets, logging grants and signing secrets still require the full bootstrap.')
    print('Next upload signing secret versions, set the pinned certificate variable, and grant the publisher testing-only access to app.kardo in Play Console.')


if __name__ == '__main__':
    main()
